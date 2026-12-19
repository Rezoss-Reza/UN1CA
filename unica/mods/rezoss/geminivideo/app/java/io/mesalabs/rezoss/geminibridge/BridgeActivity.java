// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.rezoss.geminibridge;

import android.app.Activity;
import android.content.ContentUris;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.method.ScrollingMovementMethod;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Test UI. Launcher entry ignores extras; the DUMP-protected ".AdbRun" alias accepts:
 *   --es prompt "<text>"  [--el media_id <MediaStore image id>]  [--ez cover false]  [--es account <email>]  [--es aspect 9:16|16:9]
 */
public final class BridgeActivity extends Activity {
    private static final int REQ_PICK = 1;

    private final Handler main = new Handler(Looper.getMainLooper());
    private EditText prompt;
    private CheckBox cover;
    private TextView status, log;
    private Uri image;
    private String account;
    private String aspect;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad * 3, pad, pad);
        root.setFitsSystemWindows(true);

        prompt = new EditText(this);
        prompt.setHint("Prompt, e.g. Animate this photo: gentle camera push-in");
        root.addView(prompt);

        Button pick = new Button(this);
        pick.setText("Pick photo (optional)");
        pick.setOnClickListener(v -> startActivityForResult(new Intent(MediaStore.ACTION_PICK_IMAGES), REQ_PICK));
        root.addView(pick);

        cover = new CheckBox(this);
        cover.setText("Cover the screen while driving Gemini");
        cover.setChecked(true);
        root.addView(cover);

        Button run = new Button(this);
        run.setText("Generate video in Gemini");
        run.setOnClickListener(v -> start(prompt.getText().toString(), image, cover.isChecked()));
        root.addView(run);

        status = new TextView(this);
        root.addView(status);

        log = new TextView(this);
        log.setTextIsSelectable(true);
        log.setMovementMethod(new ScrollingMovementMethod());
        log.setTypeface(android.graphics.Typeface.MONOSPACE);
        log.setTextSize(11);
        root.addView(log, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);

        DriverService.setListener(line -> main.post(() -> log.append(line + "\n")));
        if (DriverService.get() == null && !DriverService.enable(this)) {
            status.setText("Cannot enable the driver: grant WRITE_SECURE_SETTINGS, or enable it in Accessibility settings.");
        }
        handleAdb(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleAdb(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        DriverService d = DriverService.get();
        status.setText(d == null ? "Driver: not connected" : d.isBusy() ? "Driver: running" : "Driver: ready"
                + (image != null ? "\nPhoto: " + image : ""));
    }

    @Override
    protected void onDestroy() {
        DriverService.setListener(null);
        super.onDestroy();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req == REQ_PICK && res == RESULT_OK && data != null) {
            image = data.getData();
            status.setText("Photo: " + image);
        }
    }

    private void handleAdb(Intent i) {
        if (i == null || i.getComponent() == null || !i.getComponent().getClassName().endsWith(".AdbRun")) return;
        String p = i.getStringExtra("prompt");
        if (p == null) return;
        long id = i.getLongExtra("media_id", -1);
        Uri img = id > 0 ? ContentUris.withAppendedId(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL), id) : null;
        prompt.setText(p);
        image = img;
        cover.setChecked(i.getBooleanExtra("cover", true));
        account = i.getStringExtra("account");
        aspect = i.getStringExtra("aspect");
        setIntent(new Intent(this, BridgeActivity.class)); // do not re-run on recreate
        start(p, img, cover.isChecked());
    }

    /** Waits up to ~6 s for the accessibility driver to bind, then submits the job. */
    private void start(String p, Uri img, boolean useCover) {
        startWhenReady(p, img, useCover, 20);
    }

    private void startWhenReady(String p, Uri img, boolean useCover, int triesLeft) {
        DriverService d = DriverService.get();
        if (d == null) {
            if (triesLeft == 0) {
                status.setText("Driver did not connect; check Accessibility settings.");
                return;
            }
            DriverService.enable(this);
            main.postDelayed(() -> startWhenReady(p, img, useCover, triesLeft - 1), 300);
            return;
        }
        DriverService.Job job = new DriverService.Job();
        job.prompt = p;
        job.image = img;
        job.cover = useCover;
        job.account = account;
        job.aspect = aspect;
        if (!d.submit(job)) {
            status.setText("Driver busy or not ready");
            return;
        }
        status.setText("Running…");
    }
}
