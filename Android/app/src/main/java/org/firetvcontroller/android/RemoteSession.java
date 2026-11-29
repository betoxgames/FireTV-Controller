package org.firetvcontroller.android;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

/** Remote operations on one authorized transport. An unacknowledged input is never replayed. */
final class RemoteSession implements AutoCloseable {
    static final int UP = 19, DOWN = 20, LEFT = 21, RIGHT = 22, OK = 23;
    static final int BACK = 4, HOME = 3, MENU = 82;

    private static final String HELPER = "/data/local/tmp/firetv-controller-android-v4.jar";
    private static final String READY = "FIRETV_READY_4";
    private static final String SUCCESS = "FIRETV_OK";
    private static final String FAILURE = "FIRETV_ERROR";
    private static final String POWER_REPORT = "dumpsys power | grep -E 'mWakefulness=|Display Power: state='";
    private static final String WAKE = "input keyevent 224";
    private static final String SLEEP = "input keyevent 223";

    enum Power { AWAKE, ASLEEP, UNKNOWN }

    private final AdbConnection connection;
    private AdbConnection.Shell helper;
    private AdbConnection.Shell shell;

    RemoteSession(AdbConnection connection) {
        this.connection = connection;
    }

    void prepare(byte[] dexJar) throws IOException {
        try {
            helper = openHelper();
        } catch (AdbConnection.ServiceException unavailable) {
            try {
                connection.upload(HELPER, dexJar, AdbConnection.deadline(4000));
                helper = openHelper();
            } catch (AdbConnection.ServiceException incompatible) {
                // Newer Fire OS builds can provide input via their system shell only.
                shell();
            }
        }
    }

    private AdbConnection.Shell openHelper() throws IOException {
        long deadline = AdbConnection.deadline(3000);
        AdbConnection.Shell candidate = connection.shell(
                "CLASSPATH=" + HELPER + ":/system/framework/input.jar app_process /system/bin org.firetvcontroller.remote.FastRemote",
                deadline);
        try {
            for (int i = 0; i < 12; i++) {
                if (candidate.readLine(deadline).equals(READY)) return candidate;
            }
            throw new AdbConnection.ServiceException("Helper unavailable");
        } catch (IOException failure) {
            candidate.close();
            throw failure;
        }
    }

    void ping() throws IOException {
        if (helper != null) {
            if (!helperCommand("P", 1800)) throw new IOException("Helper ping failed");
        } else {
            run(":", 1800);
        }
    }

    boolean key(int key) throws IOException {
        switch (key) {
            case UP: case DOWN: case LEFT: case RIGHT: case OK: case BACK: case HOME: case MENU:
                return helper != null ? helperCommand("K " + key, 1800) : run("input keyevent " + key, 2300).success;
            default:
                throw new IllegalArgumentException("Unknown remote key");
        }
    }

    boolean text(RemoteText delta) throws IOException {
        if (delta.empty()) return true;
        if (helper != null) {
            if (delta.erase > 0 && !helperCommand("D " + delta.erase, 18000)) return false;
            return delta.append.isEmpty() || helperCommand("T " + Base64.getEncoder()
                    .encodeToString(delta.append.getBytes(java.nio.charset.StandardCharsets.US_ASCII)), 18000);
        }
        List<String> commands = new ArrayList<>();
        if (delta.erase > 0) {
            StringBuilder keys = new StringBuilder("input keyevent");
            for (int i = 0; i < delta.erase; i++) keys.append(" 67");
            commands.add(keys.toString());
        }
        commands.addAll(textCommands(delta.append));
        return run(String.join(" && ", commands), 18000).success;
    }

    static List<String> textCommands(String text) {
        List<String> commands = new ArrayList<>();
        int start = 0;
        int split;
        while ((split = text.indexOf("%s", start)) >= 0) {
            commands.add(textCommand(text.substring(start, split + 1)));
            start = split + 1;
        }
        if (start < text.length()) commands.add(textCommand(text.substring(start)));
        return commands;
    }

    private static String textCommand(String text) {
        return "input text '" + text.replace(" ", "%s").replace("'", "'\\''") + "'";
    }

    boolean power(boolean wakeOnly) throws IOException, InterruptedException {
        Power current = readPower();
        if (wakeOnly && current == Power.AWAKE) return true;
        Power desired = !wakeOnly && current == Power.AWAKE ? Power.ASLEEP : Power.AWAKE;
        String command = desired == Power.AWAKE ? WAKE : SLEEP;
        for (int attempt = 0; attempt < 2; attempt++) {
            if (!run(command, 2700).success) continue;
            for (int poll = 0; poll < 3; poll++) {
                if (poll != 0) Thread.sleep(240);
                Power observed = readPower();
                if (observed == desired || observed == Power.UNKNOWN) return true;
            }
        }
        return false;
    }

    private Power readPower() throws IOException {
        return parsePower(run(POWER_REPORT, 2300).output);
    }

    static Power parsePower(String report) {
        for (String line : report.split("\n")) {
            String state = line.trim();
            if (state.startsWith("mWakefulness=")) {
                if (state.equals("mWakefulness=Awake")) return Power.AWAKE;
                if (Arrays.asList("mWakefulness=Asleep", "mWakefulness=Dozing", "mWakefulness=Dreaming")
                        .contains(state)) return Power.ASLEEP;
            }
        }
        if (report.contains("Display Power: state=OFF")) return Power.ASLEEP;
        if (report.contains("Display Power: state=ON")) return Power.AWAKE;
        return Power.UNKNOWN;
    }

    private boolean helperCommand(String command, int timeout) throws IOException {
        long deadline = AdbConnection.deadline(timeout);
        helper.sendLine(command, deadline);
        String response = helper.readLine(deadline);
        if (response.equals(SUCCESS)) return true;
        if (response.equals(FAILURE)) return false;
        throw new IOException("Unexpected input reply");
    }

    private AdbConnection.Shell shell() throws IOException {
        if (shell == null) shell = connection.shell("exec sh", AdbConnection.deadline(2300));
        return shell;
    }

    private Result run(String command, int timeout) throws IOException {
        AdbConnection.Shell channel = shell();
        long deadline = AdbConnection.deadline(timeout);
        // Only fixed operations and single-quoted, normalized input reach this shell.
        channel.sendLine("if { " + command + "; } 2>/dev/null; then printf '\\nFIRETV_OK\\n'; "
                + "else printf '\\nFIRETV_ERROR\\n'; fi", deadline);
        StringBuilder output = new StringBuilder();
        for (int i = 0; i < 128; i++) {
            String line = channel.readLine(deadline);
            if (line.equals(SUCCESS)) return new Result(true, output.toString());
            if (line.equals(FAILURE)) return new Result(false, output.toString());
            output.append(line).append('\n');
        }
        throw new IOException("Unexpected shell output");
    }

    @Override public void close() { connection.close(); }

    private static final class Result {
        final boolean success;
        final String output;

        Result(boolean success, String output) {
            this.success = success;
            this.output = output;
        }
    }
}
