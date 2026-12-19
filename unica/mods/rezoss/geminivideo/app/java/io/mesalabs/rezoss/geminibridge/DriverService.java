// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.rezoss.geminibridge;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.hardware.HardwareBuffer;
import android.view.Display;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.app.ActivityOptions;
import android.app.KeyguardManager;
import android.app.Notification;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Accessibility driver. Runs one generation job at a time on a worker thread:
 * share photo+prompt into Gemini -> Create videos -> Send -> wait for Gemini's
 * "video is ready" notification -> reopen that chat -> More options -> Save video
 * -> find the MP4 in MediaStore.
 */
public final class DriverService extends AccessibilityService {
    static final String TAG = "GeminiBridge";

    interface Listener {
        void onLog(String line);
    }

    interface Callback {
        /** Exactly one of video / error is non-null. */
        void onResult(Uri video, String error);
    }

    static final class Job {
        String id = java.util.UUID.randomUUID().toString();
        String prompt;
        Uri image; // any readable image Uri (MediaStore or picker); null = text only
        Uri preparedImage; // already served by ImageProvider; skips the copy
        boolean returnToCaller; // Back out of Gemini to the app that started the job (Gallery)
        Callback callback;
        volatile boolean cancelled;
        boolean cover = true;
        long readyTimeoutMs = 8 * 60_000L;
        String account; // optional: required substring of Gemini's "Signed in as" label (e.g. email)
        String aspect; // optional: "9:16" or "16:9", set with Gemini's Aspect ratio control
    }

    static final class Fail extends Exception {
        Fail(String m) {
            super(m);
        }
    }

    private static volatile DriverService sInstance;
    private static volatile Listener sListener;

    private final Handler main = new Handler(Looper.getMainLooper());
    private HandlerThread workerThread;
    private Handler worker;
    private volatile boolean busy;
    private volatile Job current;
    private View cover;
    private volatile Bitmap shot;
    private ObjectAnimator sweepAnim;
    private TextView banner;
    private volatile boolean coverWanted;
    private File logFile;
    private int dumpSeq;

    // Ready-notification handshake.
    private volatile String awaitKey;
    private volatile PendingIntent readyIntent;
    private volatile CountDownLatch readyLatch;

    static DriverService get() {
        return sInstance;
    }

    static void setListener(Listener l) {
        sListener = l;
    }

    /** Adds this driver to enabled_accessibility_services (needs WRITE_SECURE_SETTINGS). */
    static boolean enable(Context c) {
        String me = new ComponentName(c, DriverService.class).flattenToString();
        ContentResolver r = c.getContentResolver();
        try {
            String cur = Settings.Secure.getString(r, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (cur == null || !cur.contains(me)) {
                Settings.Secure.putString(r, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                        cur == null || cur.isEmpty() ? me : cur + ":" + me);
            }
            Settings.Secure.putInt(r, Settings.Secure.ACCESSIBILITY_ENABLED, 1);
            return true;
        } catch (SecurityException e) {
            Log.w(TAG, "WRITE_SECURE_SETTINGS missing", e);
            return false;
        }
    }

    @Override
    protected void onServiceConnected() {
        sInstance = this;
        workerThread = new HandlerThread("gemini-bridge");
        workerThread.start();
        worker = new Handler(workerThread.getLooper());
        File dir = new File(getFilesDir(), "logs");
        dir.mkdirs();
        logFile = new File(dir, "run.log");
        log("driver connected");
    }

    @Override
    public boolean onUnbind(Intent intent) {
        sInstance = null;
        if (workerThread != null) workerThread.quitSafely();
        return super.onUnbind(intent);
    }

    @Override
    public void onInterrupt() {}

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e.getEventType() != AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) return;
        if (e.getPackageName() == null || !Ui.GSA.contentEquals(e.getPackageName())) return;
        if (!(e.getParcelableData() instanceof Notification)) return;
        Notification n = (Notification) e.getParcelableData();
        CharSequence text = n.extras.getCharSequence(Notification.EXTRA_TEXT);
        String key = awaitKey;
        log("GSA notification: " + text);
        // The ready notification quotes the prompt ("Your video is ready: <prompt>").
        if (key != null && text != null && text.toString().contains(key) && n.contentIntent != null) {
            readyIntent = n.contentIntent;
            CountDownLatch l = readyLatch;
            if (l != null) l.countDown();
        }
    }

    boolean isBusy() {
        return busy;
    }

    synchronized boolean submit(Job job) {
        if (busy || worker == null) return false;
        busy = true;
        current = job;
        worker.post(() -> {
            long t0 = SystemClock.elapsedRealtime();
            Uri out = null;
            String error = null;
            try {
                out = run(job);
                log(String.format(Locale.ROOT, "RESULT OK %s (%.1f s)", out, (SystemClock.elapsedRealtime() - t0) / 1000.0));
            } catch (Fail | RuntimeException | IOException | InterruptedException ex) {
                error = ex instanceof Fail ? ex.getMessage() : ex.getClass().getSimpleName() + ": " + ex.getMessage();
                log("RESULT FAIL " + ex);
                dump("fail");
            } finally {
                awaitKey = null;
                hideCover();
                shot = null;
                current = null;
                busy = false;
                if (job.callback != null) {
                    try {
                        job.callback.onResult(out, error);
                    } catch (RuntimeException ignored) {
                    }
                }
            }
        });
        return true;
    }

    /** Stops local driving/waiting. A request already sent keeps rendering in Gemini. */
    void cancel(String id) {
        Job j = current;
        if (j == null || !j.id.equals(id)) return;
        j.cancelled = true;
        CountDownLatch l = readyLatch;
        if (l != null) l.countDown();
        log("job cancelled by caller");
    }

    // ---------------------------------------------------------------- job

    private Uri run(Job job) throws Fail, IOException, InterruptedException {
        if (((KeyguardManager) getSystemService(KEYGUARD_SERVICE)).isKeyguardLocked()) {
            throw new Fail("device is locked; Gemini cannot open over the lock screen");
        }
        String prompt = job.prompt == null ? "" : job.prompt.trim();
        if (prompt.isEmpty()) throw new Fail("empty prompt");

        Uri shared = job.preparedImage;
        if (shared == null && job.image != null) {
            shared = copyInput(job.image);
            log("input copied -> " + shared);
        }

        String caller = activePackage();
        coverWanted = job.cover;
        if (job.cover) {
            captureCaller();
            showCover("Creating video with Gemini…");
        }
        launchGemini(prompt, shared);

        String promptHead = prompt.length() > 24 ? prompt.substring(0, 24) : prompt;
        AccessibilityNodeInfo acct = waitFor("Gemini account menu", Ui.id(Ui.ID_ACCOUNT), 20_000);
        CharSequence who = acct.getContentDescription();
        log("Gemini account: " + who);
        if (job.account != null && (who == null || !who.toString().contains(job.account))) {
            dump("wrong-account");
            throw new Fail("Gemini is signed in to a different account than '" + job.account + "'");
        }
        if (shared != null) {
            waitFor("attached picture", Ui.desc(Ui.DESC_ATTACHED_PICTURE), 15_000);
            int n = Ui.findAll(this, Ui.desc(Ui.DESC_ATTACHED_PICTURE)).size();
            if (n != 1) {
                dump("attachments");
                throw new Fail("expected 1 attached picture in Gemini, found " + n);
            }
        }
        // Gemini usually drops EXTRA_TEXT on image shares. Then the driver enters the job's own
        // prompt (user opted in; only the authorized Photo Editor -> qwen path reaches here) and,
        // if that does not produce exactly the prompt, hands the paste to the user.
        boolean fromShare = waitForOptional(Ui.textStarts(promptHead), 5_000) != null;
        log(fromShare ? "prompt arrived with the share" : "Gemini dropped the shared prompt; hand-off to user");
        sleep(800);
        dump("launched");

        click("attach", waitFor("attach button", Ui.desc(Ui.DESC_ATTACH), 5_000));
        waitFor("Create videos item", Ui.text(Ui.TEXT_CREATE_VIDEOS), 5_000);
        AccessibilityNodeInfo limit = Ui.find(this, Ui.textStarts(Ui.TEXT_LIMIT_PREFIX));
        if (limit != null) {
            dump("video-limit");
            performGlobalAction(GLOBAL_ACTION_BACK); // close the sheet; nothing was sent
            throw new Fail("Gemini video limit reached (" + limit.getText() + ")");
        }
        click("create videos", waitFor("Create videos item", Ui.text(Ui.TEXT_CREATE_VIDEOS), 5_000));
        waitFor("Videos chip", Ui.text(Ui.TEXT_VIDEOS_CHIP), 5_000);
        sleep(500);
        if (job.aspect != null) setAspect(job.aspect);
        dump("video-mode");
        if (fromShare && Ui.find(this, Ui.textStarts(promptHead)) == null) {
            throw new Fail("prompt text missing after selecting video tool");
        }

        long savedSince = System.currentTimeMillis() / 1000;
        awaitKey = promptHead;
        readyIntent = null;
        readyLatch = new CountDownLatch(1);

        if (shared != null) waitGone("photo upload", Ui.desc(Ui.DESC_LOADER), 90_000);
        Ui.Pred started = Ui.any(Ui.any(Ui.id(Ui.ID_WORKING), Ui.id(Ui.ID_PLAYER)),
                Ui.any(Ui.desc(Ui.DESC_STOP), Ui.id(Ui.ID_USER_MESSAGE)));
        if (fromShare) {
            click("send", waitFor("Send", Ui.desc(Ui.DESC_SEND), 5_000));
            // Text-to-video shows the "Generating your video" header; photo-to-video only a generic
            // status with a Stop button. Either way the sent message appears in the history list.
            waitFor("generation started", started, 30_000);
        } else if (enterPrompt(prompt)) {
            click("send", waitFor("Send", Ui.desc(Ui.DESC_SEND), 5_000));
            waitFor("generation started", started, 30_000);
        } else {
            handPromptToUser(prompt, started);
        }
        AccessibilityNodeInfo sent = Ui.find(this, Ui.id(Ui.ID_USER_MESSAGE));
        if (sent != null && sent.getText() != null && sent.getText().length() > 0) {
            String t = sent.getText().toString().trim();
            awaitKey = t.length() > 24 ? t.substring(0, 24) : t; // what was really sent
        }
        log("generation started");
        dump("generating");

        // Leave Gemini while Google renders; the user is back where they started (Gallery).
        leaveGemini(job, caller);
        hideCover();

        boolean signalled = readyLatch.await(job.readyTimeoutMs, TimeUnit.MILLISECONDS);
        if (job.cancelled) throw new Fail("cancelled");
        if (!signalled || readyIntent == null) {
            throw new Fail("no 'video ready' notification within " + job.readyTimeoutMs / 1000 + " s");
        }
        log("ready notification received");

        if (job.cover) {
            captureCaller(); // the user is back on Gallery here
            showCover("Saving video…");
        }
        openPendingIntent(readyIntent);
        Ui.Pred video = Ui.any(Ui.id(Ui.ID_PLAYER), Ui.id(Ui.ID_THUMBNAIL));
        waitFor("video player or thumbnail", video, 20_000);
        sleep(800);
        AccessibilityNodeInfo player = newestVideo(video);
        if (player == null) throw new Fail("video disappeared from the chat");
        sleep(800);
        dump("ready");

        // A tall (9:16) video can push its action row below the screen: scroll the chat to it.
        AccessibilityNodeInfo options = optionsBelow(player);
        for (int i = 0; options == null && i < 5; i++) {
            if (!dismissReviewPrompt()) scrollChat();
            player = waitFor("video player or thumbnail", video, 10_000);
            player = newestVideo(video);
            if (player == null) break;
            options = optionsBelow(player);
        }
        if (options == null) {
            dump("no-options");
            throw new Fail("More options button not found under the video");
        }
        click("more options", options);
        click("save video", waitFor("Save video item", Ui.text(Ui.TEXT_SAVE_VIDEO), 5_000));

        Uri saved = waitForSavedVideo(savedSince, 45_000);
        leaveGemini(job, caller);
        return saved;
    }

    private void launchGemini(String prompt, Uri image) {
        Intent i = new Intent(Intent.ACTION_SEND)
                .setComponent(new ComponentName(Ui.BARD, "com.google.android.apps.bard.shellapp.BardEntryPointActivity"))
                .putExtra(Intent.EXTRA_TEXT, prompt)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (image != null) {
            i.setType(getContentResolver().getType(image));
            i.putExtra(Intent.EXTRA_STREAM, image);
            // Text and image in one clip item as well as the extras; Gemini sometimes drops
            // EXTRA_TEXT for image shares.
            i.setClipData(new ClipData("shared", new String[] {i.getType()}, new ClipData.Item(prompt, null, image)));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } else {
            i.setType("text/plain");
        }
        log("launch Gemini (" + (image == null ? "text only" : "with image") + ")");
        startActivity(i);
    }

    @SuppressWarnings("deprecation") // ALLOWED is the only value before API 36
    private void openPendingIntent(PendingIntent pi) throws Fail {
        ActivityOptions o = ActivityOptions.makeBasic();
        o.setPendingIntentBackgroundActivityStartMode(android.os.Build.VERSION.SDK_INT >= 36
                ? ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS
                : ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
        try {
            pi.send(this, 0, null, null, null, null, o.toBundle());
        } catch (PendingIntent.CanceledException e) {
            throw new Fail("ready notification intent was cancelled");
        }
    }

    private String activePackage() {
        AccessibilityNodeInfo r = getRootInActiveWindow();
        return r == null || r.getPackageName() == null ? null : r.getPackageName().toString();
    }

    private static boolean isGemini(String pkg) {
        return Ui.GSA.equals(pkg) || Ui.BARD.equals(pkg);
    }

    /** Back out of Gemini only (never presses Back in any other app). */
    private void leaveGemini(Job job, String caller) throws InterruptedException {
        if (!job.returnToCaller) {
            startActivity(new Intent(this, BridgeActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
            return;
        }
        for (int i = 0; i < 4 && isGemini(activePackage()); i++) {
            performGlobalAction(GLOBAL_ACTION_BACK);
            sleep(700);
        }
        log("left Gemini -> " + activePackage() + " (started from " + caller + ")");
    }

    /**
     * Gemini's Play Store rating sheet (in-app review) covers the chat. Closing it with Back is
     * "not now": nothing is rated or submitted.
     */
    private boolean dismissReviewPrompt() throws InterruptedException {
        if (!Ui.PLAY_STORE.equals(activePackage())) return false;
        log("Gemini opened a Play Store rating prompt; closing it (Back = not now)");
        performGlobalAction(GLOBAL_ACTION_BACK);
        sleep(1200);
        return true;
    }

    /** Newest video = bottom-most player/thumbnail in the chat. */
    private AccessibilityNodeInfo newestVideo(Ui.Pred video) {
        AccessibilityNodeInfo best = null;
        for (AccessibilityNodeInfo n : Ui.findAll(this, video)) {
            if (best == null || Ui.bounds(n).top > Ui.bounds(best).top) best = n;
        }
        return best;
    }

    /** Scrolls the conversation towards its end (scroll action, else an upward swipe). */
    private void scrollChat() throws InterruptedException {
        AccessibilityNodeInfo bottom = Ui.find(this, Ui.id(Ui.ID_SCROLL_BOTTOM));
        if (bottom != null && bottom.isClickable() && bottom.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            log("scroll chat (scroll-to-bottom button)");
            sleep(900);
            return;
        }
        AccessibilityNodeInfo list = Ui.find(this, Ui.id(Ui.ID_HISTORY));
        if (list != null && list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
            log("scroll chat (action)");
            sleep(700);
            return;
        }
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        Path path = new Path();
        // Right margin, beside (not on) the video so the swipe cannot open or play it.
        float x = dm.widthPixels * 0.93f;
        path.moveTo(x, dm.heightPixels * 0.70f);
        path.lineTo(x, dm.heightPixels * 0.35f);
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 350)).build();
        CountDownLatch done = new CountDownLatch(1);
        main.post(() -> dispatchGesture(g, new GestureResultCallback() {
            @Override
            public void onCompleted(GestureDescription d) {
                done.countDown();
            }

            @Override
            public void onCancelled(GestureDescription d) {
                done.countDown();
            }
        }, null));
        done.await(3, TimeUnit.SECONDS);
        log("scroll chat (swipe)");
        sleep(900);
    }

    /** The options button of the video message: first one whose top is at/below the player. */
    private AccessibilityNodeInfo optionsBelow(AccessibilityNodeInfo player) {
        Rect p = Ui.bounds(player);
        AccessibilityNodeInfo best = null;
        int bestTop = Integer.MAX_VALUE;
        for (AccessibilityNodeInfo n : Ui.findAll(this, Ui.id(Ui.ID_OPTIONS))) {
            int top = Ui.bounds(n).top;
            if (top >= p.bottom - 4 && top < bestTop) {
                best = n;
                bestTop = top;
            }
        }
        return best;
    }

    private Uri copyInput(Uri src) throws IOException {
        String type = getContentResolver().getType(src);
        String ext = type != null && type.endsWith("png") ? ".png"
                : type != null && type.endsWith("webp") ? ".webp"
                : type != null && type.contains("hei") ? ".heic" : ".jpg";
        File dir = ImageProvider.dir(this);
        File[] old = dir.listFiles();
        if (old != null) for (File f : old) f.delete();
        File dst = new File(dir, "photo-" + System.currentTimeMillis() + ext);
        try (InputStream in = getContentResolver().openInputStream(src);
                OutputStream out = new FileOutputStream(dst)) {
            if (in == null) throw new IOException("cannot open " + src);
            byte[] buf = new byte[65536];
            for (int r; (r = in.read(buf)) > 0; ) out.write(buf, 0, r);
        }
        return ImageProvider.uriFor(dst);
    }

    private Uri waitForSavedVideo(long sinceSec, long timeoutMs) throws Fail, InterruptedException {
        long end = SystemClock.elapsedRealtime() + timeoutMs;
        Uri base = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL);
        String[] cols = {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.SIZE, MediaStore.Video.VideoColumns.DURATION};
        while (SystemClock.elapsedRealtime() < end) {
            try (Cursor c = getContentResolver().query(base, cols,
                    MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ? AND " + MediaStore.MediaColumns.DATE_ADDED + " >= ?",
                    new String[] {"gemini_generated_video_%", String.valueOf(sinceSec - 5)},
                    MediaStore.MediaColumns._ID + " DESC")) {
                if (c != null && c.moveToFirst()) {
                    Uri u = ContentUris.withAppendedId(base, c.getLong(0));
                    log("saved " + c.getString(2) + c.getString(1) + " size=" + c.getLong(3) + " durMs=" + c.getLong(4));
                    return u;
                }
            }
            sleep(1000);
        }
        throw new Fail("saved video did not appear in MediaStore (READ_MEDIA_VIDEO granted?)");
    }

    // ---------------------------------------------------------------- ui primitives

    private AccessibilityNodeInfo waitFor(String what, Ui.Pred p, long timeoutMs) throws Fail, InterruptedException {
        long end = SystemClock.elapsedRealtime() + timeoutMs;
        while (SystemClock.elapsedRealtime() < end) {
            Job j = current;
            if (j != null && j.cancelled) throw new Fail("cancelled");
            if (dismissReviewPrompt()) continue;
            if (Ui.find(this, Ui.id(Ui.ID_DIALOG_PANEL)) != null && Ui.find(this, Ui.id(Ui.ID_CONSENT_TITLE)) == null) {
                handDialogToUser();
                end = SystemClock.elapsedRealtime() + timeoutMs;
                continue;
            }
            if (Ui.find(this, Ui.id(Ui.ID_CONSENT_TITLE)) != null) {
                dump("consent");
                // Legal consent belongs to the account owner: never tap "Agree" for them.
                throw new Fail("Gemini shows its one-time 'Creating content from images and files' consent "
                        + "for this account; accept it yourself in Gemini once, then retry");
            }
            AccessibilityNodeInfo n = Ui.find(this, p);
            if (n != null) return n;
            sleep(300);
        }
        dump("timeout-" + what.replace(' ', '_'));
        throw new Fail("timed out waiting for " + what);
    }

    /**
     * Enters the job's own prompt (Gallery preset or the user's freestyle text) into Gemini's
     * empty message box. Only reached from an authorized job (signature-protected provider,
     * qwen accepts Photo Editor only). Returns false, leaving the box empty, unless the box ends
     * up holding exactly the prompt; the caller then hands the paste to the user.
     */
    private boolean enterPrompt(String prompt) throws Fail, InterruptedException {
        AccessibilityNodeInfo box = Ui.find(this, Ui.id(Ui.ID_INPUT));
        if (box == null) return false;
        click("focus message box", box);
        AccessibilityNodeInfo field = editable();
        if (field == null) return false;
        if (setText(field, prompt) && promptIs(prompt)) {
            log("prompt entered (set text)");
            return true;
        }
        setText(editable(), "");
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        CountDownLatch copied = new CountDownLatch(1);
        main.post(() -> { cm.setPrimaryClip(ClipData.newPlainText("Gen Video prompt", prompt)); copied.countDown(); });
        copied.await(2, TimeUnit.SECONDS);
        field = editable();
        if (field != null && field.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
            sleep(700);
            if (promptIs(prompt)) {
                log("prompt entered (paste)");
                return true;
            }
        }
        log("prompt entry did not match; clearing the box");
        AccessibilityNodeInfo f = editable();
        if (f != null) setText(f, "");
        return false;
    }

    private AccessibilityNodeInfo editable() {
        AccessibilityNodeInfo f = findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (f != null && f.isEditable()) return f;
        for (AccessibilityNodeInfo n : Ui.findAll(this, AccessibilityNodeInfo::isEditable)) return n;
        return null;
    }

    private boolean setText(AccessibilityNodeInfo field, String text) throws InterruptedException {
        if (field == null) return false;
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        boolean ok = field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
        sleep(700);
        return ok;
    }

    /** The box holds exactly the prompt (whitespace-normalized). */
    private boolean promptIs(String prompt) {
        AccessibilityNodeInfo f = editable();
        if (f == null || f.getText() == null || f.isShowingHintText()) return false;
        String want = prompt.trim().replaceAll("\\s+", " ");
        String got = f.getText().toString().trim().replaceAll("\\s+", " ");
        return want.equals(got);
    }

    /** Picks Landscape (16:9) or Portrait (9:16) in Gemini's video-mode Aspect ratio control. */
    private void setAspect(String aspect) throws Fail, InterruptedException {
        String want = "9:16".equals(aspect) ? Ui.TEXT_PORTRAIT : Ui.TEXT_LANDSCAPE;
        Ui.Pred chosen = Ui.desc(Ui.DESC_ASPECT_PREFIX + ", " + want);
        AccessibilityNodeInfo control = waitFor("Aspect ratio control", Ui.descStarts(Ui.DESC_ASPECT_PREFIX), 5_000);
        if (chosen.test(control)) {
            log("aspect ratio already " + want);
            return;
        }
        click("aspect ratio", control);
        click("aspect " + want, waitFor(want + " option", Ui.text(want), 5_000));
        waitFor("aspect ratio set to " + want, chosen, 5_000);
        log("aspect ratio set to " + want);
    }

    /** Like waitFor, but returns null on timeout instead of failing. */
    private AccessibilityNodeInfo waitForOptional(Ui.Pred p, long timeoutMs) throws Fail, InterruptedException {
        try {
            return waitFor("optional", p, timeoutMs);
        } catch (Fail f) {
            Job j = current;
            if (j != null && j.cancelled) throw f;
            return null;
        }
    }

    /**
     * Gemini dropped the shared prompt. The user sends it themself: we put it on the clipboard,
     * focus the (empty) message box, lift the cover and show a banner, then wait for their Send.
     * The driver does not enter text and does not tap Send in this path.
     */
    private void handPromptToUser(String prompt, Ui.Pred started) throws Fail, InterruptedException {
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        main.post(() -> cm.setPrimaryClip(ClipData.newPlainText("Gen Video prompt", prompt)));
        AccessibilityNodeInfo box = Ui.find(this, Ui.id(Ui.ID_INPUT));
        if (box != null) click("focus message box", box);
        boolean covered = coverWanted;
        coverWanted = false; // a Gemini dialog answered meanwhile must not re-cover the screen
        hideCover();
        String head = prompt.length() > 60 ? prompt.substring(0, 60) + "…" : prompt;
        showBanner("Gemini didn't receive your prompt.\nPaste it in the message box and tap Send.\n\n"
                + "Copied: “" + head + "”");
        log("waiting for the user to paste and send the prompt");
        try {
            waitFor("user to send the prompt", started, 180_000);
        } finally {
            hideBanner();
            coverWanted = covered;
        }
        log("user sent the prompt");
        if (covered) showCover("Creating video with Gemini…");
    }

    private void showBanner(String msg) {
        main.post(() -> {
            WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
            if (banner == null) {
                banner = new TextView(this);
                banner.setBackgroundColor(0xF01A73E8);
                banner.setTextColor(Color.WHITE);
                banner.setTextSize(16);
                int pad = (int) (16 * getResources().getDisplayMetrics().density);
                banner.setPadding(pad, pad, pad, pad);
                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                        WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
                        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                        // Not touchable: Gemini underneath stays fully usable.
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                                | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                        PixelFormat.TRANSLUCENT);
                lp.gravity = Gravity.TOP;
                lp.y = (int) (120 * getResources().getDisplayMetrics().density);
                wm.addView(banner, lp);
            }
            banner.setText(msg);
        });
    }

    private void hideBanner() {
        main.post(() -> {
            if (banner != null) {
                ((WindowManager) getSystemService(WINDOW_SERVICE)).removeView(banner);
                banner = null;
            }
        });
    }

    /** Gemini confirmations are the user's decision: uncover the screen and wait for their tap. */
    private void handDialogToUser() throws Fail, InterruptedException {
        boolean covered = coverWanted;
        hideCover();
        dump("user-confirm");
        AccessibilityNodeInfo msg = Ui.find(this, Ui.id("android:id/message"));
        log("Gemini asks: \"" + (msg == null ? "?" : msg.getText()) + "\" - waiting for you to answer on screen");
        long end = SystemClock.elapsedRealtime() + 120_000;
        while (Ui.find(this, Ui.id(Ui.ID_DIALOG_PANEL)) != null) {
            if (SystemClock.elapsedRealtime() > end) throw new Fail("Gemini confirmation not answered within 2 min");
            sleep(400);
        }
        log("confirmation answered");
        if (covered) showCover("Creating video with Gemini…");
    }

    private void waitGone(String what, Ui.Pred p, long timeoutMs) throws Fail, InterruptedException {
        long end = SystemClock.elapsedRealtime() + timeoutMs;
        while (SystemClock.elapsedRealtime() < end) {
            if (Ui.find(this, p) == null) return;
            sleep(500);
        }
        dump("timeout-" + what.replace(' ', '_'));
        throw new Fail("timed out waiting for " + what + " to finish");
    }

    /** Click via a clickable ancestor, else a tap gesture at the node centre. */
    private void click(String what, AccessibilityNodeInfo n) throws Fail, InterruptedException {
        AccessibilityNodeInfo c = n;
        for (int i = 0; i < 6 && c != null; i++, c = c.getParent()) {
            if (c.isClickable() && c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                log("click " + what + " (node)");
                sleep(700);
                return;
            }
        }
        Rect r = Ui.bounds(n);
        if (r.isEmpty()) throw new Fail("cannot click " + what + ": empty bounds");
        Path path = new Path();
        path.moveTo(r.centerX(), r.centerY());
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 60)).build();
        CountDownLatch done = new CountDownLatch(1);
        boolean[] ok = {false};
        main.post(() -> dispatchGesture(g, new GestureResultCallback() {
            @Override
            public void onCompleted(GestureDescription d) {
                ok[0] = true;
                done.countDown();
            }

            @Override
            public void onCancelled(GestureDescription d) {
                done.countDown();
            }
        }, null));
        done.await(3, TimeUnit.SECONDS);
        if (!ok[0]) throw new Fail("tap gesture for " + what + " was cancelled");
        log("click " + what + " (tap " + r.centerX() + "," + r.centerY() + ")");
        sleep(700);
    }

    /**
     * Snapshot of what the user is looking at (Gallery's Gen Video progress screen), taken before
     * Gemini comes to the front. The cover shows it so the user keeps seeing Gallery.
     */
    private void captureCaller() throws InterruptedException {
        CountDownLatch done = new CountDownLatch(1);
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(), new TakeScreenshotCallback() {
                @Override
                public void onSuccess(ScreenshotResult r) {
                    HardwareBuffer hb = r.getHardwareBuffer();
                    try {
                        Bitmap hw = Bitmap.wrapHardwareBuffer(hb, r.getColorSpace());
                        if (hw != null) {
                            shot = hw.copy(Bitmap.Config.ARGB_8888, false);
                            hw.recycle();
                        }
                    } finally {
                        hb.close();
                        done.countDown();
                    }
                }

                @Override
                public void onFailure(int code) {
                    log("screenshot failed (" + code + "); using the plain cover");
                    done.countDown();
                }
            });
        } catch (RuntimeException e) {
            log("screenshot unavailable: " + e);
            done.countDown();
        }
        done.await(2, TimeUnit.SECONDS);
    }

    private void showCover(String msg) {
        main.post(() -> {
            WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
            if (cover != null) {
                if (cover instanceof TextView) ((TextView) cover).setText(msg);
                return;
            }
            Bitmap s = shot;
            if (s != null) {
                FrameLayout f = new FrameLayout(this);
                ImageView img = new ImageView(this);
                img.setScaleType(ImageView.ScaleType.FIT_XY);
                img.setImageBitmap(s);
                f.addView(img, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT));
                // Soft light sweep so the still image reads as "working", like Gallery's effect.
                int w = getResources().getDisplayMetrics().widthPixels;
                View sweep = new View(this);
                sweep.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                        new int[] {0x00FFFFFF, 0x38FFFFFF, 0x00FFFFFF}));
                f.addView(sweep, new FrameLayout.LayoutParams(w / 2, FrameLayout.LayoutParams.MATCH_PARENT));
                sweepAnim = ObjectAnimator.ofFloat(sweep, View.TRANSLATION_X, -w / 2f, w);
                sweepAnim.setDuration(1600);
                sweepAnim.setRepeatCount(ValueAnimator.INFINITE);
                sweepAnim.start();
                cover = f;
            } else {
                TextView t = new TextView(this);
                t.setBackgroundColor(0xF2101418);
                t.setTextColor(Color.WHITE);
                t.setTextSize(18);
                t.setGravity(Gravity.CENTER);
                t.setText(msg);
                cover = t;
            }
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    // Not touchable: our tap gestures must reach Gemini underneath.
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.OPAQUE);
            // Full screen incl. status bar and cutout so the snapshot lines up 1:1.
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            lp.setFitInsetsTypes(0);
            wm.addView(cover, lp);
        });
    }

    private void hideCover() {
        main.post(() -> {
            if (sweepAnim != null) {
                sweepAnim.cancel();
                sweepAnim = null;
            }
            if (cover != null) {
                ((WindowManager) getSystemService(WINDOW_SERVICE)).removeView(cover);
                cover = null;
            }
        });
    }

    private static void sleep(long ms) throws InterruptedException {
        Thread.sleep(ms);
    }

    // ---------------------------------------------------------------- logging

    void log(String msg) {
        String line = new SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new Date()) + " " + msg;
        Log.i(TAG, msg);
        if (logFile != null) {
            try (FileWriter w = new FileWriter(logFile, true)) {
                w.write(line + "\n");
            } catch (IOException ignored) {
            }
        }
        Listener l = sListener;
        if (l != null) l.onLog(line);
    }

    private void dump(String step) {
        File dir = new File(getFilesDir(), "logs");
        File f = new File(dir, String.format(Locale.ROOT, "dump-%02d-%s.txt", ++dumpSeq, step));
        try (FileWriter w = new FileWriter(f)) {
            w.write(Ui.dump(this));
        } catch (IOException ignored) {
        }
        Log.i(TAG, "dump -> " + f);
    }
}
