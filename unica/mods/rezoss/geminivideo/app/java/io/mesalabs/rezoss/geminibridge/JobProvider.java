// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.rezoss.geminibridge;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.util.Log;

import java.io.Closeable;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * ROM-internal job API (signature permission GEMINI_BRIDGE), used by the UN1CA video provider
 * as Gallery Gen Video's fallback after Samsung fails.
 *
 * call("status")                      -> {installed, driver}
 * call("generate", id, {image: read PFD (JPEG bytes), output: write PFD, prompt})
 *     output receives: int 0, int length, MP4 bytes  |  int -1, UTF message
 * call("cancel", id)                  -> stops local waiting (a sent request keeps rendering in Gemini)
 */
public final class JobProvider extends ContentProvider {
    private static final String TAG = DriverService.TAG;
    private static final int MAX_IMAGE = 24 * 1024 * 1024;
    private static final int MAX_VIDEO = 96 * 1024 * 1024;

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        try {
            return callChecked(method, arg, extras);
        } catch (RuntimeException e) {
            Log.w(TAG, "call " + method + " rejected for uid " + android.os.Binder.getCallingUid(), e);
            throw e;
        }
    }

    private Bundle callChecked(String method, String arg, Bundle extras) {
        Context c = getContext();
        Bundle out = new Bundle();
        if ("status".equals(method)) {
            DriverService d = DriverService.get();
            if (d == null) DriverService.enable(c);
            out.putBoolean("installed", true);
            out.putBoolean("driver", d != null);
            return out;
        }
        if (arg == null || !arg.matches("[a-f0-9-]{36}")) throw new IllegalArgumentException("Invalid job ID");
        if ("cancel".equals(method)) {
            DriverService d = DriverService.get();
            if (d != null) d.cancel(arg);
            return out;
        }
        if (!"generate".equals(method) || extras == null) throw new IllegalArgumentException("Unknown method");
        String prompt = extras.getString("prompt");
        if (prompt == null || prompt.trim().isEmpty() || prompt.length() > 8000) throw new IllegalArgumentException("Invalid prompt");
        ParcelFileDescriptor image, output;
        ParcelFileDescriptor receivedIn = extras.getParcelable("image", ParcelFileDescriptor.class);
        ParcelFileDescriptor receivedOut = extras.getParcelable("output", ParcelFileDescriptor.class);
        if (receivedIn == null || receivedOut == null) throw new IllegalArgumentException("Missing pipes");
        try {
            image = ParcelFileDescriptor.dup(receivedIn.getFileDescriptor());
            output = ParcelFileDescriptor.dup(receivedOut.getFileDescriptor());
        } catch (IOException e) {
            throw new IllegalStateException("Cannot take pipes");
        } finally {
            close(receivedIn);
            close(receivedOut);
        }
        String a = extras.getString("aspect");
        String aspect = "9:16".equals(a) || "16:9".equals(a) ? a : null;
        new Thread(() -> runJob(c, arg, prompt, aspect, image, output), "gemini-bridge-job").start();
        out.putBoolean("accepted", true);
        return out;
    }

    private static void runJob(Context c, String id, String prompt, String aspect, ParcelFileDescriptor image, ParcelFileDescriptor output) {
        try (DataOutputStream result = new DataOutputStream(new ParcelFileDescriptor.AutoCloseOutputStream(output))) {
            try {
                File photo = readImage(c, image);
                DriverService d = DriverService.get();
                if (d == null) {
                    DriverService.enable(c);
                    long end = SystemClock.elapsedRealtime() + 6000;
                    while ((d = DriverService.get()) == null && SystemClock.elapsedRealtime() < end) Thread.sleep(200);
                }
                if (d == null) throw new IOException("Gemini bridge accessibility driver is not running");

                CountDownLatch done = new CountDownLatch(1);
                Uri[] video = new Uri[1];
                String[] error = new String[1];
                DriverService.Job job = new DriverService.Job();
                job.id = id;
                job.prompt = prompt;
                job.aspect = aspect;
                job.preparedImage = ImageProvider.uriFor(photo);
                job.cover = true;
                job.returnToCaller = true;
                job.readyTimeoutMs = 7 * 60_000L; // inside the caller's 10 min deadline
                job.callback = (v, e) -> {
                    video[0] = v;
                    error[0] = e;
                    done.countDown();
                };
                if (!d.submit(job)) throw new IOException("Another Gemini video is already running");
                done.await(9, TimeUnit.MINUTES);
                if (video[0] == null) throw new IOException(error[0] == null ? "Gemini timed out" : error[0]);

                byte[] mp4 = readAll(c.getContentResolver().openInputStream(video[0]), MAX_VIDEO);
                if (mp4.length < 12 || mp4[4] != 'f' || mp4[5] != 't' || mp4[6] != 'y' || mp4[7] != 'p') {
                    throw new IOException("Gemini saved an invalid MP4");
                }
                result.writeInt(0);
                result.writeInt(mp4.length);
                result.write(mp4);
                result.flush();
                Log.i(TAG, "job " + id + " returned " + mp4.length + " bytes");
            } catch (Exception failure) {
                String msg = failure.getMessage() == null ? "Gemini app video failed" : failure.getMessage();
                Log.w(TAG, "job " + id + " failed: " + msg);
                result.writeInt(-1);
                result.writeUTF(msg.substring(0, Math.min(400, msg.length())));
                result.flush();
            }
        } catch (IOException ignored) {
            // caller closed its end (cancelled)
        } finally {
            close(image);
            close(output);
        }
    }

    private static File readImage(Context c, ParcelFileDescriptor image) throws IOException {
        byte[] bytes = readAll(new ParcelFileDescriptor.AutoCloseInputStream(image), MAX_IMAGE);
        if (bytes.length < 4 || (bytes[0] & 0xff) != 0xFF || (bytes[1] & 0xff) != 0xD8) throw new IOException("Photo must be JPEG");
        File dir = ImageProvider.dir(c);
        File[] old = dir.listFiles();
        if (old != null) for (File f : old) f.delete();
        File f = new File(dir, "gallery-" + System.currentTimeMillis() + ".jpg");
        try (OutputStream o = new FileOutputStream(f)) {
            o.write(bytes);
        }
        return f;
    }

    private static byte[] readAll(InputStream in, int limit) throws IOException {
        if (in == null) throw new IOException("Cannot open stream");
        try (InputStream src = in; java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream()) {
            byte[] buf = new byte[65536];
            for (int n; (n = src.read(buf)) != -1; ) {
                if (b.size() + n > limit) throw new IOException("Data exceeds limit");
                b.write(buf, 0, n);
            }
            return b.toByteArray();
        }
    }

    private static void close(Closeable c) {
        if (c != null) try {
            c.close();
        } catch (IOException ignored) {
        }
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Cursor query(Uri uri, String[] p, String s, String[] a, String o) {
        throw new UnsupportedOperationException();
    }

    @Override
    public Uri insert(Uri uri, ContentValues v) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int delete(Uri uri, String s, String[] a) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int update(Uri uri, ContentValues v, String s, String[] a) {
        throw new UnsupportedOperationException();
    }
}
