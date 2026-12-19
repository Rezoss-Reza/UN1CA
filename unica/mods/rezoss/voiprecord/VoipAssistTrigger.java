/*
 * Copyright (C) 2026 Rezoss
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.mesalabs.rezoss.voip;

import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.media.AudioRecordingConfiguration;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.provider.Settings;
import android.util.Log;

import java.lang.reflect.Method;
import java.util.List;

/**
 * One UI 9.5 "Record calls in other apps" trigger for the One UI 9.0 TeleService.
 *
 * Port of the 9.5 TeleService SamsungVoipAssistReceiver + SamsungVoipRecordFeature:
 * when AudioService reports AUDIO_MODE -> MODE_IN_COMMUNICATION, resolve the VoIP app
 * and ask CallAssistant (content://com.samsung.android.callassistant.voipprovider,
 * method startVoipAssist) to offer its VoIP recorder. CallAssistant re-checks the
 * user's toggle and allowed apps itself.
 *
 * Transactional (Telecom-managed) VoIP calls report com.android.server.telecom as the
 * caller, so the app is resolved like 9.5 (audio parameter g_call_voip_package_name),
 * with fallbacks to the VOICE_COMMUNICATION recorder/player owner. Every entry point
 * catches Throwable: this runs inside the persistent phone process.
 */
public final class VoipAssistTrigger extends BroadcastReceiver {
    private static final String TAG = "RezossVoipAssist";

    private static final String ACTION_AUDIO_MODE = "android.samsung.media.action.AUDIO_MODE";
    private static final String EXTRA_AUDIO_MODE = "android.samsung.media.extra.AUDIO_MODE";
    private static final String EXTRA_PACKAGES = "android.intent.extra.PACKAGES";
    private static final String PARAM_VOIP_PACKAGE = "g_call_voip_package_name";
    private static final String PROVIDER_URI = "content://com.samsung.android.callassistant.voipprovider";
    private static final String KEY_ALLOW_APPS = "record_calls_in_other_apps_allow_apps";
    private static final String KEY_SCAM_DETECTION = "voice_phishing_detection";
    private static final String KEY_SCAM_ALLOW_APPS = "scam_detection_allow_apps";

    private static final int MAX_ATTEMPTS = 10;
    private static final long RETRY_DELAY_MS = 500L;

    private static VoipAssistTrigger sInstance;

    private final Context mContext;
    private final Handler mHandler;
    // Only touched on mHandler's thread (receiver is registered with mHandler).
    private int mMode;
    private int mSession;

    private VoipAssistTrigger(Context context, Handler handler) {
        mContext = context;
        mHandler = handler;
    }

    /** Called from PhoneApp.onCreate() (user 0, after PhoneGlobals.onCreate()). */
    public static void start(Context context) {
        try {
            synchronized (VoipAssistTrigger.class) {
                if (sInstance != null) {
                    return;
                }
                Context app = context.getApplicationContext();
                if (app == null) {
                    app = context;
                }
                HandlerThread thread = new HandlerThread(TAG);
                thread.start();
                VoipAssistTrigger receiver = new VoipAssistTrigger(app, new Handler(thread.getLooper()));
                AudioManager am = app.getSystemService(AudioManager.class);
                receiver.mMode = am != null ? am.getMode() : AudioManager.MODE_NORMAL;
                app.registerReceiver(receiver, new IntentFilter(ACTION_AUDIO_MODE), null,
                        receiver.mHandler, Context.RECEIVER_NOT_EXPORTED);
                sInstance = receiver;
                Log.i(TAG, "registered, mode=" + receiver.mMode);
            }
        } catch (Throwable t) {
            Log.e(TAG, "start failed", t);
        }
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            int mode = intent.getIntExtra(EXTRA_AUDIO_MODE, AudioManager.MODE_NORMAL);
            String caller = intent.getStringExtra(EXTRA_PACKAGES);
            if (caller == null) {
                caller = "";
            }
            if (mode == mMode) {
                return;
            }
            Log.i(TAG, "audio mode " + mMode + " -> " + mode + ", caller=" + caller);
            mMode = mode;
            mSession++;
            mHandler.removeCallbacksAndMessages(null);
            if (mode == AudioManager.MODE_IN_COMMUNICATION) {
                attempt(mSession, caller, 1);
            }
        } catch (Throwable t) {
            Log.e(TAG, "onReceive failed", t);
        }
    }

    void attempt(int session, String caller, int attempt) {
        if (session != mSession || mMode != AudioManager.MODE_IN_COMMUNICATION) {
            return;
        }
        String pkg = resolvePackage(caller);
        if (pkg != null) {
            startVoipAssist(pkg);
            return;
        }
        if (attempt >= MAX_ATTEMPTS) {
            Log.i(TAG, "no VoIP package resolved, caller=" + caller);
            return;
        }
        mHandler.postDelayed(new Retry(this, session, caller, attempt + 1), RETRY_DELAY_MS);
    }

    private String resolvePackage(String caller) {
        String pkg = candidate(caller);
        if (pkg != null) {
            return pkg;
        }
        AudioManager am = mContext.getSystemService(AudioManager.class);
        if (am == null) {
            return null;
        }
        pkg = candidate(fromAudioParameter(am));
        if (pkg != null) {
            return pkg;
        }
        pkg = fromRecordingConfigs(am);
        if (pkg != null) {
            return pkg;
        }
        return fromPlaybackConfigs(am);
    }

    /** Returns the trimmed package name if it is an installed third-party VoIP candidate. */
    private String candidate(String pkg) {
        if (pkg == null) {
            return null;
        }
        pkg = pkg.trim();
        if (pkg.isEmpty() || pkg.indexOf('=') >= 0 || pkg.indexOf(';') >= 0
                || pkg.indexOf(' ') >= 0
                || "android".equals(pkg)
                || "com.android.server.telecom".equals(pkg)
                || "com.android.phone".equals(pkg)
                || "com.samsung.android.callassistant".equals(pkg)
                || "com.samsung.android.incallui".equals(pkg)
                || "com.samsung.android.dialer".equals(pkg)) {
            return null;
        }
        try {
            mContext.getPackageManager().getApplicationInfo(pkg, 0);
            return pkg;
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    private static String fromAudioParameter(AudioManager am) {
        try {
            String raw = am.getParameters(PARAM_VOIP_PACKAGE);
            if (raw == null) {
                return null;
            }
            raw = raw.trim();
            if (raw.isEmpty()) {
                return null;
            }
            String prefix = PARAM_VOIP_PACKAGE + "=";
            for (String entry : raw.split(";")) {
                entry = entry.trim();
                if (entry.startsWith(prefix)) {
                    return entry.substring(prefix.length());
                }
            }
            return raw;
        } catch (Throwable t) {
            Log.w(TAG, "audio parameter read failed", t);
            return null;
        }
    }

    private String fromRecordingConfigs(AudioManager am) {
        try {
            List<AudioRecordingConfiguration> configs = am.getActiveRecordingConfigurations();
            if (configs == null || configs.isEmpty()) {
                return null;
            }
            Method getPackage = AudioRecordingConfiguration.class.getMethod("getClientPackageName");
            for (AudioRecordingConfiguration config : configs) {
                if (config.getClientAudioSource() != MediaRecorder.AudioSource.VOICE_COMMUNICATION) {
                    continue;
                }
                Object owner = getPackage.invoke(config);
                String pkg = owner instanceof String ? candidate((String) owner) : null;
                if (pkg != null) {
                    return pkg;
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "recording config lookup failed", t);
        }
        return null;
    }

    private String fromPlaybackConfigs(AudioManager am) {
        try {
            List<AudioPlaybackConfiguration> configs = am.getActivePlaybackConfigurations();
            if (configs == null || configs.isEmpty()) {
                return null;
            }
            Method getUid = AudioPlaybackConfiguration.class.getMethod("getClientUid");
            PackageManager pm = mContext.getPackageManager();
            for (AudioPlaybackConfiguration config : configs) {
                AudioAttributes attrs = config.getAudioAttributes();
                if (attrs == null || attrs.getUsage() != AudioAttributes.USAGE_VOICE_COMMUNICATION) {
                    continue;
                }
                Object uid = getUid.invoke(config);
                if (!(uid instanceof Integer) || ((Integer) uid) % 100000 < 10000) {
                    continue;
                }
                String[] pkgs = pm.getPackagesForUid((Integer) uid);
                if (pkgs == null) {
                    continue;
                }
                for (String p : pkgs) {
                    String pkg = candidate(p);
                    if (pkg != null) {
                        return pkg;
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "playback config lookup failed", t);
        }
        return null;
    }

    /** SamsungVoipRecordFeature.isEnabled(): (CSC RecordingAllowed || SCA) && allowed app. */
    private boolean isRecordEnabled(String pkg) {
        boolean supported = false;
        try {
            Class<?> csc = Class.forName("com.samsung.android.feature.SemCscFeature");
            Object instance = csc.getMethod("getInstance").invoke(null);
            Object value = csc.getMethod("getString", String.class, String.class)
                    .invoke(instance, "CscFeature_VoiceCall_ConfigRecording", "");
            supported = value instanceof String && ((String) value).contains("RecordingAllowed");
        } catch (Throwable t) {
            Log.w(TAG, "CSC read failed", t);
        }
        ContentResolver cr = mContext.getContentResolver();
        if (!supported && Settings.Global.getInt(cr, "call_recording_support", 0) == 1) {
            int uiType = Settings.Global.getInt(cr, "call_recording_ui_type", 0);
            supported = uiType == 0 || uiType == 1;
        }
        if (!supported) {
            Log.i(TAG, "record not supported by CSC/SCA");
            return false;
        }
        String allowApps = Settings.System.getString(cr, KEY_ALLOW_APPS);
        if (allowApps == null) {
            return true;
        }
        for (String app : allowApps.split(";")) {
            if (pkg.equals(app.trim())) {
                return true;
            }
        }
        Log.i(TAG, "record not allowed for " + pkg);
        return false;
    }

    /**
     * SamsungVoipScamGuardFeature.isEnabled(): CSC ConfigScamDetectionSolution lists
     * samsung_scam or cmcc_scam, "Scam detection in other apps" is on and the app is allowed.
     */
    private boolean isScamGuardEnabled(String pkg) {
        boolean supported = false;
        try {
            Class<?> csc = Class.forName("com.samsung.android.feature.SemCscFeature");
            Object instance = csc.getMethod("getInstance").invoke(null);
            Object value = csc.getMethod("getString", String.class, String.class)
                    .invoke(instance, "CscFeature_VoiceCall_ConfigScamDetectionSolution", "");
            if (value instanceof String) {
                for (String solution : ((String) value).split(",")) {
                    String s = solution.trim();
                    if ("samsung_scam".equals(s) || "cmcc_scam".equals(s)) {
                        supported = true;
                        break;
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "CSC scam read failed", t);
        }
        if (!supported) {
            return false;
        }
        ContentResolver cr = mContext.getContentResolver();
        // Stock default is "off" (0) whenever a Samsung scam solution is configured.
        if (Settings.System.getInt(cr, KEY_SCAM_DETECTION, 0) == 0) {
            return false;
        }
        String allowApps = Settings.System.getString(cr, KEY_SCAM_ALLOW_APPS);
        if (allowApps == null) {
            return true;
        }
        for (String app : allowApps.split(";")) {
            if (pkg.equals(app.trim())) {
                return true;
            }
        }
        Log.i(TAG, "scam guard not allowed for " + pkg);
        return false;
    }

    private void startVoipAssist(String pkg) {
        boolean record = isRecordEnabled(pkg);
        boolean scamGuard = isScamGuardEnabled(pkg);
        if (!record && !scamGuard) {
            return;
        }
        Bundle extras = new Bundle();
        extras.putBoolean("liveTranslate", false);
        extras.putBoolean("scamGuard", scamGuard);
        extras.putBoolean("record", record);
        try {
            mContext.getContentResolver().call(Uri.parse(PROVIDER_URI), "startVoipAssist", pkg, extras);
            Log.i(TAG, "startVoipAssist: " + pkg + " record=" + record + " scamGuard=" + scamGuard);
        } catch (Throwable t) {
            Log.e(TAG, "startVoipAssist failed for " + pkg, t);
        }
    }

    private static final class Retry implements Runnable {
        private final VoipAssistTrigger mTrigger;
        private final int mSession;
        private final String mCaller;
        private final int mAttempt;

        Retry(VoipAssistTrigger trigger, int session, String caller, int attempt) {
            mTrigger = trigger;
            mSession = session;
            mCaller = caller;
            mAttempt = attempt;
        }

        @Override
        public void run() {
            try {
                mTrigger.attempt(mSession, mCaller, mAttempt);
            } catch (Throwable t) {
                Log.e(TAG, "retry failed", t);
            }
        }
    }
}
