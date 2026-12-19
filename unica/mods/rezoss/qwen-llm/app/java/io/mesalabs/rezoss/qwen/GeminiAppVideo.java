// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.rezoss.qwen;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.util.Base64;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Gallery Gen Video fallback through the user's own Gemini app (io.mesalabs.rezoss.geminibridge).
 * Same prompt text as the API route; first photo only; Gemini decides length/resolution.
 */
final class GeminiAppVideo {
    private static final Uri BRIDGE = Uri.parse("content://io.mesalabs.rezoss.geminibridge.jobs");

    private GeminiAppVideo() {}

    static String prompt(JSONObject request) throws Exception {
        String text;
        if ("PROMPT".equals(request.getString("mode"))) text = request.getString("prompt");
        else {
            if (!"PRESET".equals(request.getString("mode"))) throw new IOException("Unsupported Gallery mode");
            text = OmniVideoRequest.presetPrompt(request.getString("preset"));
        }
        if (text.trim().isEmpty() || text.length() > 7000) throw new IOException("Invalid video prompt");
        // Orientation is set with Gemini's Aspect ratio control by the bridge, not in the prompt.
        return text;
    }

    static byte[] generate(Context c, VideoProvider.Job job, JSONObject request) throws Exception {
        JSONArray images = request.getJSONArray("images");
        if (images.length() < 1) throw new IOException("Gemini app video needs a photo");
        byte[] photo = Base64.decode(images.getString(0), Base64.DEFAULT);
        String text = prompt(request);
        ParcelFileDescriptor[] in = ParcelFileDescriptor.createPipe(), out = ParcelFileDescriptor.createPipe();
        DataInputStream reply = new DataInputStream(new ParcelFileDescriptor.AutoCloseInputStream(out[0]));
        job.bridge = reply;
        Thread watchdog = new Thread(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                if (job.cancelled || SystemClock.elapsedRealtime() > job.deadline) { close(reply); return; }
                try { Thread.sleep(500); } catch (InterruptedException e) { return; }
            }
        }, "UN1CA-GeminiApp-deadline");
        watchdog.start();
        try {
            Bundle args = new Bundle();
            args.putParcelable("image", in[0]);
            args.putParcelable("output", out[1]);
            args.putString("prompt", text);
            args.putString("aspect", request.optString("aspect"));
            Bundle accepted;
            try {
                accepted = c.getContentResolver().call(BRIDGE, "generate", job.id, args);
            } catch (RuntimeException unavailable) {
                android.util.Log.w("UN1CA_VIDEO", "Gemini bridge call failed", unavailable);
                throw new IOException("Gemini bridge is unavailable (" + unavailable.getClass().getSimpleName()
                        + (unavailable.getMessage() == null ? "" : ": " + unavailable.getMessage()) + ")");
            } finally {
                close(in[0]);
                close(out[1]);
            }
            if (accepted == null || !accepted.getBoolean("accepted")) throw new IOException("Gemini bridge did not accept the request");
            try (OutputStream writer = new ParcelFileDescriptor.AutoCloseOutputStream(in[1])) {
                writer.write(photo);
            }
            int status = reply.readInt();
            if (status != 0) throw new IOException(reply.readUTF());
            int length = reply.readInt();
            if (length < 12 || length > 96 * 1024 * 1024) throw new IOException("Invalid video length");
            byte[] video = new byte[length];
            reply.readFully(video);
            return video;
        } catch (IOException e) {
            if (job.cancelled) throw new IOException("Video generation cancelled");
            if (SystemClock.elapsedRealtime() > job.deadline) throw new IOException("Gemini app video timed out");
            throw e;
        } finally {
            watchdog.interrupt();
            close(reply);
            close(in[1]);
        }
    }

    static void cancel(Context c, String id) {
        try { c.getContentResolver().call(BRIDGE, "cancel", id, null); } catch (RuntimeException ignored) {}
    }

    private static void close(Closeable x) {
        if (x != null) try { x.close(); } catch (IOException ignored) {}
    }
}
