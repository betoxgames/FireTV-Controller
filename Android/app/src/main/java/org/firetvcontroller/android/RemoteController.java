package org.firetvcontroller.android;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

final class RemoteController {
    enum State { UNCONFIGURED, OFFLINE, CONNECTING, AUTHORIZE, CONNECTED }

    interface Listener {
        void status(State state, long milliseconds);
        void notice(String message);
        void powerBusy(boolean busy);
    }

    interface Completion { void done(boolean success); }

    private static final int HEARTBEAT_MS = 8000;
    private final Context context;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ScheduledThreadPoolExecutor worker = new ScheduledThreadPoolExecutor(1, task -> {
        Thread thread = new Thread(task, "Remote");
        thread.setDaemon(true);
        return thread;
    });
    private Endpoint endpoint;
    private boolean active;
    private boolean hasNetwork;
    private volatile boolean autoReconnect = true;
    private boolean tryWhenNetworkArrives;
    private volatile boolean wakePending;
    private Run run;
    private State state;
    private int queuedKeys;

    // Credentials and the helper bytes are loaded lazily, on the worker.
    private AdbIdentity identity;
    private byte[] helper;

    RemoteController(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
        worker.setRemoveOnCancelPolicy(true);
    }

    void start(Endpoint target, boolean auto, boolean network) {
        active = true;
        endpoint = target;
        autoReconnect = auto;
        hasNetwork = network;
        wakePending = true;
        tryWhenNetworkArrives = true;
        reconnect();
    }

    void configure(Endpoint target, boolean auto) {
        boolean changed = endpoint == null || !endpoint.host.equals(target.host) || endpoint.port != target.port;
        endpoint = target;
        autoReconnect = auto;
        if (changed) wakePending = true;
        if (changed || state != State.CONNECTED) reconnect();
    }

    void networkChanged(boolean available) {
        hasNetwork = available;
        if (!active) return;
        if (!available) {
            stopRun();
            display(endpoint == null ? State.UNCONFIGURED : State.OFFLINE, -1);
        } else if (tryWhenNetworkArrives || autoReconnect) {
            reconnect();
        }
    }

    void reconnect() {
        if (!active) return;
        stopRun();
        if (endpoint == null) {
            display(State.UNCONFIGURED, -1);
        } else if (!hasNetwork) {
            tryWhenNetworkArrives = true;
            display(State.OFFLINE, -1);
        } else {
            tryWhenNetworkArrives = false;
            Run next = new Run(endpoint);
            run = next;
            display(State.CONNECTING, -1);
            worker.execute(next::connect);
        }
    }

    void stop() {
        active = false;
        stopRun();
    }

    void destroy() {
        stop();
        worker.shutdownNow();
    }

    private void stopRun() {
        if (run != null) run.cancel();
        run = null;
        queuedKeys = 0;
        listener.powerBusy(false);
    }

    private void display(State next, long milliseconds) {
        state = next;
        listener.status(next, milliseconds);
    }

    void key(int key) {
        Run current = run;
        if (state != State.CONNECTED || current == null || queuedKeys >= 10) return;
        RemoteSession expected = current.remote;
        if (expected == null) return;
        queuedKeys++;
        long queued = System.nanoTime();
        worker.execute(() -> {
            current.onMain(() -> queuedKeys--);
            if (!current.isCurrent(expected) || elapsed(queued) > 700) return;
            current.operation(expected, remote -> remote.key(key), success -> {
                if (!success && state == State.CONNECTED) listener.notice("No se pudo enviar el botón.");
            });
        });
    }

    void text(RemoteText delta, Completion completion) {
        Run current = run;
        RemoteSession expected = current == null ? null : current.remote;
        if (state != State.CONNECTED || expected == null) {
            completion.done(false);
            return;
        }
        worker.execute(() -> current.operation(expected, remote -> remote.text(delta), completion));
    }

    void power() {
        Run current = run;
        RemoteSession expected = current == null ? null : current.remote;
        if (state != State.CONNECTED || expected == null) {
            if (state == State.OFFLINE) {
                wakePending = true;
                reconnect();
            }
            return;
        }
        listener.powerBusy(true);
        worker.execute(() -> current.operation(expected, remote -> remote.power(false), success -> {
            listener.powerBusy(false);
            if (!success && state == State.CONNECTED) listener.notice("La TV no confirmó el cambio de encendido.");
        }));
    }

    private byte[] helperBytes() throws IOException {
        if (helper == null) {
            try (InputStream source = context.getAssets().open("FastRemote.jar");
                 ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
                byte[] bytes = new byte[4096];
                int count;
                while ((count = source.read(bytes)) != -1) buffer.write(bytes, 0, count);
                helper = buffer.toByteArray();
            }
        }
        return helper;
    }

    private static long elapsed(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    private interface Operation {
        boolean run(RemoteSession session) throws IOException, InterruptedException;
    }

    private final class Run {
        final Endpoint target;
        volatile boolean stopped;
        volatile AdbConnection adb;
        volatile RemoteSession remote;
        private ScheduledFuture<?> scheduled;
        private long lastTraffic;
        private int failures;

        Run(Endpoint target) {
            this.target = target;
        }

        void connect() {
            if (stopped) return;
            AdbConnection link = new AdbConnection();
            adb = link;
            if (stopped) {
                link.close();
                return;
            }
            onMain(() -> display(State.CONNECTING, -1));
            try {
                if (identity == null) identity = new AdbIdentity();
                link.connect(target.address, target.port, identity,
                        () -> onMain(() -> display(State.AUTHORIZE, -1)));
                RemoteSession connected = new RemoteSession(link);
                boolean woke = !wakePending || connected.power(true);
                if (stopped) return;
                connected.prepare(helperBytes());
                long measured = System.nanoTime();
                connected.ping();
                long latency = elapsed(measured);
                if (stopped) return;
                remote = connected;
                onMain(() -> {
                    wakePending = false;
                    display(State.CONNECTED, latency);
                    if (!woke) listener.notice("La TV no confirmó el despertar. Prueba el botón de encendido.");
                });
                lastTraffic = System.nanoTime();
                failures = 0;
                schedule(this::heartbeat, HEARTBEAT_MS);
            } catch (Exception e) {
                lost();
            }
        }

        boolean isCurrent(RemoteSession expected) {
            return !stopped && expected != null && remote == expected;
        }

        void operation(RemoteSession expected, Operation command, Completion completion) {
            if (!isCurrent(expected)) {
                onMain(() -> completion.done(false));
                return;
            }
            long start = System.nanoTime();
            try {
                boolean success = command.run(expected);
                long latency = elapsed(start);
                lastTraffic = System.nanoTime();
                onMain(() -> {
                    if (success) display(State.CONNECTED, latency);
                    completion.done(success);
                });
            } catch (IOException | InterruptedException failure) {
                lost();
                onMain(() -> completion.done(false));
            }
        }

        void heartbeat() {
            RemoteSession expected = remote;
            if (!isCurrent(expected)) return;
            long wait = HEARTBEAT_MS - elapsed(lastTraffic);
            if (wait > 0) {
                schedule(this::heartbeat, wait);
                return;
            }
            operation(expected, connected -> {
                connected.ping();
                return true;
            }, success -> { });
            if (isCurrent(expected)) schedule(this::heartbeat, HEARTBEAT_MS);
        }

        void lost() {
            remote = null;
            AdbConnection link = adb;
            adb = null;
            if (link != null) link.close();
            onMain(() -> {
                display(State.OFFLINE, -1);
                listener.powerBusy(false);
            });
            if (autoReconnect) {
                int delay = Math.min(15000, 2000 << Math.min(failures++, 3));
                schedule(() -> {
                    if (autoReconnect) connect();
                }, delay);
            }
        }

        synchronized void schedule(Runnable action, long delay) {
            if (!stopped) scheduled = worker.schedule(action, delay, TimeUnit.MILLISECONDS);
        }

        synchronized void cancel() {
            stopped = true;
            if (scheduled != null) scheduled.cancel(false);
            AdbConnection link = adb;
            if (link != null) link.close();
        }

        void onMain(Runnable action) {
            main.post(() -> {
                if (run == this && !stopped) action.run();
            });
        }
    }
}
