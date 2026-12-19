/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * Routes Samsung AASAservice ScamCallDetector verdicts (k2/b.b) to the ROM's local
 * Gemma backend (AIOSKernelService LocalInferenceService, task=scam) instead of the
 * EUX "dummy adapter" that always answers false. Transcripts stay on the device and
 * are never logged.
 */
package io.mesalabs.rezoss.scam;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Message;
import android.os.Messenger;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

public final class ScamDetectorBridge {
    private static final String TAG = "RezossScamDetect";
    private static final ComponentName ENGINE = new ComponentName(
            "com.samsung.android.aioskernelservice", "io.mesalabs.rezoss.nudge.LocalInferenceService");
    /** Settings.Global switch; 0 restores Samsung's stock (dummy) detector. */
    private static final String SETTING = "rezoss_scam_llm";
    private static final long BIND_WAIT_MS = 1500;
    private static final long RESULT_WAIT_MS = 4500;
    private static final long REQUEST_DEADLINE_MS = 8000;
    private static final long WARMUP_DEADLINE_MS = 45000;
    private static final long LATE_VERDICT_TTL_MS = 60000;
    private static final int MAX_TEXT_CHARS = 1500;

    private static final Object LOCK = new Object();
    private static Context sContext;
    private static HandlerThread sThread;
    private static Handler sHandler;
    private static Messenger sReply;
    private static Messenger sService;
    private static boolean sBound;
    private static CountDownLatch sConnected = new CountDownLatch(1);
    private static Pending sInFlight;
    private static Pending sLastDone;
    private static boolean sWarmed;

    private static final class Pending {
        final boolean warmup;
        final long sentAt = SystemClock.elapsedRealtime();
        final CountDownLatch done = new CountDownLatch(1);
        String verdict;
        String status;
        long doneAt;
        boolean consumed;

        Pending(boolean warmup) {
            this.warmup = warmup;
        }

        boolean scam() {
            return !warmup && "SCAM".equals(verdict);
        }
    }

    private static final ServiceConnection CONNECTION = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            synchronized (LOCK) {
                sService = new Messenger(service);
                sConnected.countDown();
            }
            Log.i(TAG, "engine connected");
            warmup();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            synchronized (LOCK) {
                sService = null;
                sConnected = new CountDownLatch(1);
                sWarmed = false;
                finish(sInFlight, null, "engine_died");
            }
            Log.w(TAG, "engine disconnected");
        }

        @Override
        public void onBindingDied(ComponentName name) {
            onServiceDisconnected(name);
            Context context;
            synchronized (LOCK) {
                context = sContext;
                if (sBound && context != null) {
                    try {
                        context.unbindService(this);
                    } catch (Throwable ignored) {
                    }
                    sBound = false;
                }
            }
            ensureBound();
        }
    };

    private static final class HandlerExecutor implements Executor {
        private final Handler handler;

        HandlerExecutor(Handler handler) {
            this.handler = handler;
        }

        @Override
        public void execute(Runnable command) {
            handler.post(command);
        }
    }

    private ScamDetectorBridge() {
    }

    /** Called from ScamCallDetector.onCreate(): the client binds when scam guard starts for a call. */
    public static void onServiceCreate(Context context) {
        try {
            synchronized (LOCK) {
                if (sContext == null && context != null) sContext = context.getApplicationContext();
                if (sThread == null) {
                    sThread = new HandlerThread(TAG);
                    sThread.start();
                    sHandler = new Handler(sThread.getLooper()) {
                        @Override
                        public void handleMessage(Message msg) {
                            onReply(msg);
                        }
                    };
                    sReply = new Messenger(sHandler);
                }
            }
            if (!enabled()) return;
            ensureBound();
            warmup();
        } catch (Throwable t) {
            Log.w(TAG, "onServiceCreate failed: " + t.getClass().getSimpleName());
        }
    }

    /** Called from ScamCallDetector.onDestroy(). */
    public static void onServiceDestroy() {
        try {
            synchronized (LOCK) {
                if (sBound && sContext != null) {
                    try {
                        sContext.unbindService(CONNECTION);
                    } catch (Throwable ignored) {
                    }
                }
                sBound = false;
                sService = null;
                sConnected = new CountDownLatch(1);
                sWarmed = false;
                finish(sInFlight, null, "detector_destroyed");
                sLastDone = null;
            }
        } catch (Throwable t) {
            Log.w(TAG, "onServiceDestroy failed: " + t.getClass().getSimpleName());
        }
    }

    /**
     * Replacement for k2/b.b(String). Blocks the calling binder thread for at most
     * ~6 s; a verdict that arrives after the wait is reported on the next call.
     */
    public static boolean isScam(String text) {
        try {
            if (text == null || text.trim().isEmpty() || !enabled()) return false;
            long started = SystemClock.elapsedRealtime();
            Messenger service = awaitService();
            if (service == null) {
                Log.i(TAG, "engine unavailable");
                return consumeLate();
            }

            // One request at a time (the backend answers "busy" otherwise). Let a running
            // warm-up or earlier classification finish first, within the wait budget.
            Pending previous;
            synchronized (LOCK) {
                previous = sInFlight;
            }
            if (previous != null && !await(previous, RESULT_WAIT_MS)) {
                return consumeLate();
            }
            if (consumeLate()) return true;

            String input = text.length() > MAX_TEXT_CHARS ? text.substring(text.length() - MAX_TEXT_CHARS) : text;
            Pending request = send(input, false);
            if (request == null) return false;
            long left = RESULT_WAIT_MS - (SystemClock.elapsedRealtime() - started);
            if (!await(request, Math.max(500, left))) {
                Log.i(TAG, "verdict pending after waitMs=" + (SystemClock.elapsedRealtime() - started));
                return false;
            }
            synchronized (LOCK) {
                if (request.scam() && !request.consumed) {
                    request.consumed = true;
                    Log.i(TAG, "verdict=SCAM totalMs=" + (SystemClock.elapsedRealtime() - started));
                    return true;
                }
            }
            Log.i(TAG, "verdict=" + (request.verdict == null ? request.status : request.verdict)
                    + " totalMs=" + (SystemClock.elapsedRealtime() - started));
            return false;
        } catch (Throwable t) {
            Log.w(TAG, "isScam failed: " + t.getClass().getSimpleName());
            return false;
        }
    }

    private static boolean enabled() {
        Context context;
        synchronized (LOCK) {
            context = sContext;
        }
        if (context == null) return false;
        try {
            return Settings.Global.getInt(context.getContentResolver(), SETTING, 1) != 0;
        } catch (Throwable t) {
            return true;
        }
    }

    private static void ensureBound() {
        synchronized (LOCK) {
            if (sBound || sContext == null || sHandler == null) return;
            try {
                Intent intent = new Intent().setComponent(ENGINE);
                sBound = sContext.bindService(intent, Context.BIND_AUTO_CREATE | Context.BIND_IMPORTANT,
                        new HandlerExecutor(sHandler), CONNECTION);
                if (!sBound) {
                    try {
                        sContext.unbindService(CONNECTION);
                    } catch (Throwable ignored) {
                    }
                }
                Log.i(TAG, "bind engine=" + sBound);
            } catch (Throwable t) {
                sBound = false;
                Log.w(TAG, "bind failed: " + t.getClass().getSimpleName());
            }
        }
    }

    private static Messenger awaitService() throws InterruptedException {
        CountDownLatch connected;
        synchronized (LOCK) {
            if (sService != null) return sService;
            connected = sConnected;
        }
        ensureBound();
        connected.await(BIND_WAIT_MS, TimeUnit.MILLISECONDS);
        synchronized (LOCK) {
            return sService;
        }
    }

    private static void warmup() {
        synchronized (LOCK) {
            if (sWarmed || sService == null || sInFlight != null) return;
        }
        Pending request = send("", true);
        if (request != null) Log.i(TAG, "warmup requested");
    }

    private static Pending send(String input, boolean warmup) {
        synchronized (LOCK) {
            if (sService == null || sReply == null || sInFlight != null) return null;
            Pending request = new Pending(warmup);
            Message message = Message.obtain(null, 1);
            Bundle data = new Bundle();
            data.putString("task", "scam");
            data.putBoolean("warmup", warmup);
            data.putString("input", input);
            data.putLong("deadline", SystemClock.elapsedRealtime() + (warmup ? WARMUP_DEADLINE_MS : REQUEST_DEADLINE_MS));
            message.setData(data);
            message.replyTo = sReply;
            try {
                sService.send(message);
            } catch (Throwable t) {
                Log.w(TAG, "send failed: " + t.getClass().getSimpleName());
                return null;
            }
            sInFlight = request;
            return request;
        }
    }

    private static void onReply(Message message) {
        if (message.what != 1) return;
        Bundle data = message.getData();
        String content = data == null ? null : data.getString("content");
        String status = data == null ? null : data.getString("status");
        synchronized (LOCK) {
            Pending request = sInFlight;
            if (request == null) return;
            if (request.warmup) {
                sWarmed = "generated".equals(status);
                Log.i(TAG, "warmup status=" + status + " ms=" + (SystemClock.elapsedRealtime() - request.sentAt));
            }
            finish(request, content, status);
        }
    }

    /** Caller holds LOCK. */
    private static void finish(Pending request, String verdict, String status) {
        if (request == null) return;
        if (sInFlight == request) sInFlight = null;
        request.verdict = verdict;
        request.status = status;
        request.doneAt = SystemClock.elapsedRealtime();
        if (!request.warmup) sLastDone = request;
        request.done.countDown();
    }

    private static boolean await(Pending request, long millis) throws InterruptedException {
        return request.done.await(Math.max(1, millis), TimeUnit.MILLISECONDS);
    }

    /** A SCAM verdict that arrived after its caller stopped waiting is reported once. */
    private static boolean consumeLate() {
        synchronized (LOCK) {
            Pending last = sLastDone;
            if (last != null && last.scam() && !last.consumed
                    && SystemClock.elapsedRealtime() - last.doneAt < LATE_VERDICT_TTL_MS) {
                last.consumed = true;
                Log.i(TAG, "verdict=SCAM (late)");
                return true;
            }
            return false;
        }
    }
}
