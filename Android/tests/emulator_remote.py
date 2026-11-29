#!/usr/bin/env python3
"""Drive the APK on an Android Emulator against a local, authenticated Fire OS simulator."""
import base64
import os
import re
import secrets
import socketserver
import struct
import subprocess
import threading
import time
import xml.etree.ElementTree as ET

PACKAGE = "org.firetvcontroller.android"
PORT = int(os.environ.get("TEST_REMOTE_PORT", "15555"))
APK = os.path.abspath(os.path.join(os.path.dirname(__file__), "../../dist/Control-Remoto-Android.apk"))
ADB = ["adb", "-P", os.environ.get("TEST_ADB_SERVER_PORT", "5037"),
       "-s", os.environ.get("TEST_ANDROID_SERIAL", "emulator-5554")]
DIGEST_INFO = bytes.fromhex("3021300906052b0e03021a05000414")


def adb(*args):
    return subprocess.check_output(ADB + list(args), text=True).strip()


def wait_for(predicate, label, timeout=15):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        value = predicate()
        if value is not None and value is not False:
            return value
        time.sleep(.15)
    raise AssertionError("Timed out: " + label)


def screen():
    dumped = adb("shell", "uiautomator", "dump", "/sdcard/remote-test.xml")
    if "dumped to:" not in dumped:
        return []
    return list(ET.fromstring(adb("shell", "cat", "/sdcard/remote-test.xml")).iter("node"))


def find(label, nodes=None):
    if nodes is None:
        nodes = screen()
    return next((node for node in nodes if label.casefold() in
                 (node.get("text", "").casefold(), node.get("content-desc", "").casefold())), None)


def tap_node(node):
    assert node is not None, "Control was not found"
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))


def input_text(value):
    adb("shell", "input", "text", value.replace(" ", "%s"))


class Peer(socketserver.BaseRequestHandler):
    def take(self, size):
        data = bytearray()
        while len(data) < size:
            chunk = self.request.recv(size - len(data))
            if not chunk:
                raise EOFError()
            data.extend(chunk)
        return bytes(data)

    def receive(self):
        command, first, second, size, checksum, magic = struct.unpack("<4s5I", self.take(24))
        data = self.take(size)
        assert sum(data) == checksum and int.from_bytes(command, "little") ^ magic == 0xffffffff
        return command, first, second, data

    def send(self, command, first=0, second=0, data=b""):
        magic = int.from_bytes(command, "little") ^ 0xffffffff
        self.request.sendall(struct.pack("<4s5I", command, first, second, len(data), sum(data), magic) + data)

    def handle(self):
        tv = self.server
        try:
            assert self.receive()[0] == b"CNXN"
            token = secrets.token_bytes(20)
            self.send(b"AUTH", 1, data=token)
            command, kind, _, signature = self.receive()
            assert command == b"AUTH" and kind == 2
            if tv.key is None:
                self.send(b"AUTH", 1, data=secrets.token_bytes(20))
                command, kind, _, identity = self.receive()
                assert command == b"AUTH" and kind == 3
                encoded, device = identity.rstrip(b"\0").split(b" ", 1)
                wire = base64.b64decode(encoded, validate=True)
                assert len(wire) == 524 and int.from_bytes(wire[:4], "little") == 64
                assert device == b"Control-remoto"
                modulus = int.from_bytes(wire[8:264], "little")
                exponent = int.from_bytes(wire[520:], "little")
                assert (modulus * int.from_bytes(wire[4:8], "little")) % 2**32 == 2**32 - 1
                assert int.from_bytes(wire[264:520], "little") == 2**4096 % modulus
                tv.events.append("authorization")
                assert tv.allow.wait(30)
                tv.key = modulus, exponent
            modulus, exponent = tv.key
            recovered = pow(int.from_bytes(signature, "big"), exponent, modulus).to_bytes(256, "big")
            assert recovered == b"\x00\x01" + b"\xff" * 218 + b"\x00" + DIGEST_INFO + token
            tv.events.append("open")
            self.send(b"CNXN", 0x01000001, 4096, b"device::features=shell_v2")
            streams = {}
            while True:
                kind, host, peer, data = self.receive()
                if kind == b"OPEN":
                    service = data.rstrip(b"\0")
                    peer = host + 1000
                    if b"app_process" in service and not tv.uploaded:
                        self.send(b"CLSE", 0, host)
                        continue
                    assert service in (b"sync:", b"shell,v2,raw:exec sh") or b"app_process" in service
                    streams[peer] = service
                    self.send(b"OKAY", peer, host)
                    if b"app_process" in service:
                        self.line(host, peer, "FIRETV_READY_4")
                elif kind == b"WRTE":
                    self.send(b"OKAY", peer, host)
                    service = streams[peer]
                    if service == b"sync:":
                        if data.startswith(b"SEND"):
                            assert b"/data/local/tmp/firetv-controller-android-v4.jar," in data
                        if data.startswith(b"DATA"):
                            assert b"classes.dex" in data
                        if data.startswith(b"DONE"):
                            tv.uploaded = True
                            tv.events.append("upload")
                            self.send(b"WRTE", peer, host, b"OKAY\0\0\0\0")
                        continue
                    assert data[0] == 0 and len(data) - 5 == int.from_bytes(data[1:5], "little")
                    request = data[5:].decode().rstrip("\n")
                    if b"app_process" in service:
                        if request.startswith("K "):
                            tv.events.append(request)
                        elif request.startswith("T "):
                            fragment = base64.b64decode(request[2:]).decode()
                            tv.text += fragment
                            tv.events.append(("text", fragment))
                            if tv.drop_text_ack:
                                tv.drop_text_ack = False
                                return
                        elif request.startswith("D "):
                            tv.text = tv.text[:-int(request[2:])]
                            tv.events.append(request)
                        else:
                            assert request == "P"
                        self.line(host, peer, "FIRETV_OK")
                    elif "dumpsys power" in request:
                        self.line(host, peer, "mWakefulness=" + tv.power + "\nFIRETV_OK")
                    elif "keyevent 224" in request:
                        tv.power = "Awake"
                        tv.events.append("wake")
                        self.line(host, peer, "FIRETV_OK")
                    elif "keyevent 223" in request:
                        tv.power = "Asleep"
                        tv.events.append("sleep")
                        self.line(host, peer, "FIRETV_OK")
                    else:
                        assert request.startswith("if { :; }"), request
                        self.line(host, peer, "FIRETV_OK")
                elif kind == b"CLSE":
                    streams.pop(peer)
                    self.send(b"CLSE", peer, host)
                else:
                    assert kind == b"OKAY"
        except (EOFError, ConnectionResetError, BrokenPipeError):
            pass
        except Exception as failure:
            tv.errors.append(failure)
            raise
        finally:
            tv.events.append("close")

    def line(self, host, peer, value):
        data = (value + "\n").encode()
        self.send(b"WRTE", peer, host, b"\x01" + struct.pack("<I", len(data)) + data)


class TV(socketserver.ThreadingTCPServer):
    allow_reuse_address = True
    daemon_threads = True

    def __init__(self):
        super().__init__(("127.0.0.1", PORT), Peer)
        self.key = None
        self.allow = threading.Event()
        self.events = []
        self.errors = []
        self.power = "Asleep"
        self.text = ""
        self.uploaded = False
        self.drop_text_ack = False


def configure():
    tap_node(wait_for(lambda: find("Configurar"), "remote on launch", timeout=30))
    nodes = screen()
    fields = [n for n in nodes if n.get("class") == "android.widget.EditText"]
    assert len(fields) == 2
    tap_node(fields[0])
    input_text("10.0.2.2")
    tap_node(find("5555"))
    adb("shell", "input", "keyevent", "123", "67", "67", "67", "67")
    input_text(str(PORT))
    assert find(str(PORT)) is not None
    tap_node(wait_for(lambda: find("Conectar"), "connect button"))


def test(tv):
    component = PACKAGE + "/.MainActivity"
    adb("install", "-r", APK)
    adb("shell", "pm", "clear", PACKAGE)
    adb("shell", "settings", "put", "secure", "show_ime_with_hard_keyboard", "1")
    adb("shell", "am", "start", "-W", "-n", component)
    configure()
    wait_for(lambda: find("Autoriza en TV"), "authorization indicator")
    tv.allow.set()
    wait_for(lambda: tv.uploaded and tv.power == "Awake", "helper upload and launch wake")
    def connected_screen():
        nodes = screen()
        return nodes if any("Conectado. Latencia:" in node.get("content-desc", "") for node in nodes) else None

    nodes = wait_for(connected_screen, "connection and latency indicator")
    keys = [("Arriba", 19), ("Abajo", 20), ("Izquierda", 21), ("Derecha", 22), ("Aceptar", 23),
            ("Atrás", 4), ("Inicio", 3), ("Menú", 82)]
    for label, key in keys:
        tap_node(find(label, nodes))
    wait_for(lambda: "K 82" in tv.events, "navigation")
    assert [event for event in tv.events if isinstance(event, str) and event.startswith("K ")] == [
        "K " + str(key) for _, key in keys
    ]

    tap_node(find("Escribir", nodes))
    wait_for(lambda: find("Terminar"), "writing panel")
    input_text("hola mundo")
    wait_for(lambda: tv.text == "hola mundo", "fast input and space")
    adb("shell", "input", "keyevent", "67", "67")
    wait_for(lambda: tv.text == "hola mun", "delete twice")
    input_text("dial")
    wait_for(lambda: tv.text == "hola mundial", "replace suffix")
    adb("shell", "input", "keyevent", "21", "21", "67")
    input_text("u")
    wait_for(lambda: tv.text == "hola mundual", "edit inside field")
    adb("shell", "input", "keyevent", "123")
    input_text(" final")
    tap_node(find("Terminar"))
    wait_for(lambda: tv.text == "hola mundual final", "finish flush")
    wait_for(lambda: find("Aceptar"), "return to pad")
    assert tv.events.count("K 23") == 1

    tap_node(find("Encender o poner en reposo"))
    wait_for(lambda: tv.power == "Asleep", "sleep")
    wakes = tv.events.count("wake")
    time.sleep(9)
    assert tv.power == "Asleep" and tv.events.count("wake") == wakes
    tap_node(find("Encender o poner en reposo"))
    wait_for(lambda: tv.power == "Awake", "manual wake")
    tap_node(find("Encender o poner en reposo"))
    wait_for(lambda: tv.power == "Asleep", "sleep before closing")

    closes = tv.events.count("close")
    adb("shell", "input", "keyevent", "4")
    wait_for(lambda: tv.events.count("close") > closes, "close TCP connection")
    adb("shell", "am", "start", "-W", "-n", component)
    wait_for(lambda: tv.power == "Awake", "wake on reopen")
    assert tv.events.count("authorization") == 1
    assert tv.events.count("upload") == 1

    tv.text = ""
    tap_node(wait_for(lambda: find("Escribir"), "writing available after reopen"))
    tv.drop_text_ack = True
    before = len(tv.events)
    input_text("prueba")
    wait_for(lambda: find("Se interrumpió la escritura. Revisa el texto en la TV antes de continuar."), "unacknowledged edit warning")
    wait_for(lambda: tv.events.count("open") >= 3, "automatic reconnection")
    edits = [event for event in tv.events[before:] if isinstance(event, tuple)]
    assert tv.text and "prueba".startswith(tv.text) and edits == [("text", tv.text)], edits
    tap_node(find("Terminar"))
    assert tv.events.count("K 23") == 1

    before = len(tv.events)
    tap_node(find("Escribir"))
    input_text("listo")
    adb("shell", "input", "keyevent", "66")
    wait_for(lambda: find("Aceptar"), "return from keyboard Done")
    assert "K 23" not in tv.events[before:]

    opens = tv.events.count("open")
    adb("shell", "cmd", "connectivity", "airplane-mode", "enable")
    try:
        adb("shell", "svc", "wifi", "disable")
        wait_for(lambda: find("Sin conexión"), "offline indicator when Android loses its network")
    finally:
        adb("shell", "cmd", "connectivity", "airplane-mode", "disable")
        adb("shell", "svc", "wifi", "enable")
    wait_for(lambda: tv.events.count("open") > opens, "automatic reconnect when network returns")
    assert not tv.errors, tv.errors
    print("APK flow passed: authorization, controls, live edits, finish without OK, power, reconnect and reopen.")


if __name__ == "__main__":
    with TV() as tv:
        thread = threading.Thread(target=tv.serve_forever, daemon=True)
        thread.start()
        try:
            test(tv)
        finally:
            tv.shutdown()
