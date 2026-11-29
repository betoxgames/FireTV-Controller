package org.firetvcontroller.android;

import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** The Fire OS TCP transport. All operations except close belong to the command worker. */
final class AdbConnection implements AutoCloseable {
    interface Identity {
        byte[] sign(byte[] token) throws GeneralSecurityException;
        byte[] publicKey() throws GeneralSecurityException;
    }

    private static final int CNXN = tag("CNXN");
    private static final int AUTH = tag("AUTH");
    private static final int OPEN = tag("OPEN");
    private static final int OKAY = tag("OKAY");
    private static final int WRTE = tag("WRTE");
    private static final int CLSE = tag("CLSE");
    private static final int VERSION = 0x01000000;
    private static final int MAX_PAYLOAD = 4096;
    private static final int MAX_BUFFER = 65536;
    private static final byte[] EMPTY = new byte[0];

    private final Socket socket = new Socket();
    private final Map<Integer, Stream> streams = new HashMap<>();
    private InputStream input;
    private OutputStream output;
    private int nextId = 1;
    private boolean shellV2;

    void connect(InetAddress host, int port, Identity identity, Runnable requestingAuthorization)
            throws IOException, GeneralSecurityException {
        socket.setTcpNoDelay(true);
        socket.connect(new InetSocketAddress(host, port), 2200);
        input = new BufferedInputStream(socket.getInputStream());
        output = socket.getOutputStream();
        send(CNXN, VERSION, MAX_PAYLOAD, terminated("host::features=shell_v2"));

        long deadline = deadline(3000);
        boolean signed = false;
        boolean asked = false;
        while (true) {
            Packet packet = receive(deadline);
            if (packet.command == CNXN) {
                if (packet.first < VERSION || packet.second < MAX_PAYLOAD) {
                    throw new IOException("Invalid ADB version");
                }
                String banner = new String(packet.data, StandardCharsets.UTF_8).replace("\u0000", "");
                for (String attribute : banner.split("[;:]", -1)) {
                    if (attribute.startsWith("features=")) {
                        shellV2 = Arrays.asList(attribute.substring(9).split(",")).contains("shell_v2");
                    }
                }
                return;
            }
            if (packet.command != AUTH || packet.first != 1 || packet.data.length != 20 || asked) {
                throw new IOException("Unexpected ADB handshake");
            }
            if (signed) {
                send(AUTH, 3, 0, identity.publicKey());
                asked = true;
                requestingAuthorization.run();
                deadline = deadline(60000);
            } else {
                send(AUTH, 2, 0, identity.sign(packet.data));
                signed = true;
            }
        }
    }

    Shell shell(String command, long deadline) throws IOException {
        String service = shellV2 ? "shell,v2,raw:" : "shell:";
        return new Shell(open(service + command, deadline), shellV2);
    }

    void upload(String path, byte[] data, long deadline) throws IOException {
        try (Stream stream = open("sync:", deadline)) {
            byte[] destination = (path + ",33188").getBytes(StandardCharsets.UTF_8); // 0100644
            syncWrite(stream, "SEND", destination, deadline);
            for (int start = 0; start < data.length; start += MAX_PAYLOAD - 8) {
                int end = Math.min(start + MAX_PAYLOAD - 8, data.length);
                syncWrite(stream, "DATA", Arrays.copyOfRange(data, start, end), deadline);
            }
            stream.write(little(8).putInt(tag("DONE")).putInt(0).array(), deadline);
            ByteBuffer response = ByteBuffer.wrap(stream.read(8, deadline)).order(ByteOrder.LITTLE_ENDIAN);
            if (response.getInt() != OKAY || response.getInt() != 0) {
                throw new ServiceException("The TV rejected the helper upload");
            }
        }
    }

    private static void syncWrite(Stream stream, String type, byte[] bytes, long deadline) throws IOException {
        stream.write(little(8 + bytes.length).putInt(tag(type)).putInt(bytes.length).put(bytes).array(), deadline);
    }

    private Stream open(String service, long deadline) throws IOException {
        Stream stream = new Stream(nextId++);
        streams.put(stream.local, stream);
        try {
            send(OPEN, stream.local, 0, terminated(service));
            while (stream.remote == 0 && !stream.ended) dispatch(deadline);
            if (stream.remote == 0) throw new ServiceException("ADB service unavailable");
            return stream;
        } catch (IOException e) {
            stream.close();
            throw e;
        }
    }

    private void dispatch(long deadline) throws IOException {
        Packet packet = receive(deadline);
        if (packet.command != OKAY && packet.command != WRTE && packet.command != CLSE) {
            throw new IOException("Unexpected ADB packet");
        }
        Stream stream = streams.get(packet.second);
        if (stream == null) {
            if (packet.command == OKAY) send(CLSE, packet.second, packet.first, EMPTY);
            return;
        }
        if (packet.command == OKAY && stream.remote == 0) {
            if (packet.first == 0) throw new IOException("Invalid ADB channel");
            stream.remote = packet.first;
        }
        if (packet.command == CLSE) {
            streams.remove(stream.local);
            stream.ended = true;
            if (stream.remote != 0) send(CLSE, stream.local, stream.remote, EMPTY);
            return;
        }
        if (packet.first != stream.remote) throw new IOException("Unexpected ADB channel");
        if (packet.command == OKAY) {
            stream.waiting = false;
        } else {
            if (packet.data.length > 0) {
                stream.buffered += packet.data.length;
                if (stream.buffered > MAX_BUFFER) throw new IOException("ADB stream overflow");
                stream.queue.addLast(packet.data);
            }
            send(OKAY, stream.local, stream.remote, EMPTY);
        }
    }

    private Packet receive(long deadline) throws IOException {
        ByteBuffer header = ByteBuffer.wrap(readBytes(input, 24, deadline)).order(ByteOrder.LITTLE_ENDIAN);
        int command = header.getInt();
        int first = header.getInt();
        int second = header.getInt();
        int length = header.getInt();
        int checksum = header.getInt();
        if (header.getInt() != ~command || length < 0 || length > MAX_PAYLOAD) {
            throw new IOException("Invalid ADB packet");
        }
        byte[] data = readBytes(input, length, deadline);
        if (checksum != checksum(data)) throw new IOException("Invalid ADB checksum");
        return new Packet(command, first, second, data);
    }

    private byte[] readBytes(InputStream source, int length, long deadline) throws IOException {
        byte[] bytes = new byte[length];
        int offset = 0;
        while (offset < length) {
            long millis = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
            if (millis <= 0) throw new SocketTimeoutException();
            socket.setSoTimeout((int) millis);
            int count = source.read(bytes, offset, length - offset);
            if (count < 0) throw new EOFException();
            offset += count;
        }
        return bytes;
    }

    private void send(int command, int first, int second, byte[] data) throws IOException {
        ByteBuffer packet = little(24 + data.length);
        packet.putInt(command).putInt(first).putInt(second).putInt(data.length).putInt(checksum(data)).putInt(~command);
        output.write(packet.put(data).array());
    }

    @Override public void close() {
        try { socket.close(); } catch (IOException ignored) { }
    }

    static long deadline(int milliseconds) {
        return System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(milliseconds);
    }

    static ByteBuffer little(int size) {
        return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static byte[] terminated(String value) {
        return (value + '\0').getBytes(StandardCharsets.UTF_8);
    }

    private static int checksum(byte[] data) {
        int sum = 0;
        for (byte value : data) sum += value & 0xff;
        return sum;
    }

    private static int tag(String value) {
        return ByteBuffer.wrap(value.getBytes(StandardCharsets.US_ASCII)).order(ByteOrder.LITTLE_ENDIAN).getInt();
    }

    static final class ServiceException extends IOException {
        ServiceException(String message) { super(message); }
    }

    private static final class Packet {
        final int command;
        final int first;
        final int second;
        final byte[] data;

        Packet(int command, int first, int second, byte[] data) {
            this.command = command;
            this.first = first;
            this.second = second;
            this.data = data;
        }
    }

    private final class Stream implements AutoCloseable {
        final int local;
        final ArrayDeque<byte[]> queue = new ArrayDeque<>();
        int remote;
        int offset;
        int buffered;
        boolean waiting;
        boolean ended;

        Stream(int local) { this.local = local; }

        void write(byte[] bytes, long deadline) throws IOException {
            for (int start = 0; start < bytes.length; start += MAX_PAYLOAD) {
                if (ended) throw new ServiceException("ADB stream ended");
                if (System.nanoTime() >= deadline) throw new SocketTimeoutException();
                int end = Math.min(start + MAX_PAYLOAD, bytes.length);
                waiting = true;
                send(WRTE, local, remote, Arrays.copyOfRange(bytes, start, end));
                while (waiting && !ended) dispatch(deadline);
                if (waiting) throw new ServiceException("ADB stream ended");
            }
        }

        int readByte(long deadline) throws IOException {
            while (queue.isEmpty() && !ended) dispatch(deadline);
            if (queue.isEmpty()) throw new ServiceException("ADB stream ended");
            byte[] first = queue.getFirst();
            int value = first[offset++] & 0xff;
            buffered--;
            if (offset == first.length) {
                queue.removeFirst();
                offset = 0;
            }
            return value;
        }

        byte[] read(int length, long deadline) throws IOException {
            byte[] bytes = new byte[length];
            for (int i = 0; i < length; i++) bytes[i] = (byte) readByte(deadline);
            return bytes;
        }

        @Override public void close() {
            streams.remove(local);
            if (!ended && remote != 0) {
                try { send(CLSE, local, remote, EMPTY); } catch (IOException ignored) { }
            }
            ended = true;
        }
    }

    static final class Shell implements AutoCloseable {
        private final Stream stream;
        private final boolean framed;
        private int frameRemaining;

        Shell(Stream stream, boolean framed) {
            this.stream = stream;
            this.framed = framed;
        }

        void sendLine(String value, long deadline) throws IOException {
            byte[] bytes = (value + "\n").getBytes(StandardCharsets.UTF_8);
            if (framed) bytes = little(5 + bytes.length).put((byte) 0).putInt(bytes.length).put(bytes).array();
            stream.write(bytes, deadline);
        }

        String readLine(long deadline) throws IOException {
            StringBuilder line = new StringBuilder();
            for (int i = 0; i < 8192; i++) {
                int value = readByte(deadline);
                if (value == '\n') return line.toString();
                if (value != '\r') line.append((char) value);
            }
            throw new IOException("ADB shell response too long");
        }

        private int readByte(long deadline) throws IOException {
            if (framed) {
                while (frameRemaining == 0) {
                    int kind = stream.readByte(deadline);
                    int length = ByteBuffer.wrap(stream.read(4, deadline)).order(ByteOrder.LITTLE_ENDIAN).getInt();
                    if (length < 0 || length > MAX_BUFFER) throw new IOException("Invalid shell frame");
                    if (kind == 3) throw new ServiceException("ADB shell ended");
                    if (kind == 2) {
                        for (int i = 0; i < length; i++) stream.readByte(deadline);
                        continue;
                    }
                    if (kind != 1) throw new IOException("Invalid shell frame");
                    frameRemaining = length;
                }
                frameRemaining--;
            }
            return stream.readByte(deadline);
        }

        @Override public void close() { stream.close(); }
    }
}
