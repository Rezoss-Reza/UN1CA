// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.rezoss.geminibridge;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayList;
import java.util.List;

/** Read-only helpers over the Gemini (Google app) accessibility tree. */
final class Ui {
    static final String GSA = "com.google.android.googlequicksearchbox";
    static final String BARD = "com.google.android.apps.bard";
    private static final String ID = GSA + ":id/";

    // Selectors from the 2026-12-19 adb survey (GSA 1.0.913571982). Ids are stable across
    // languages; the two text labels below are English-only and need ids for other locales.
    static final String ID_INPUT = ID + "assistant_robin_input_collapsed_text_half_sheet";
    static final String ID_WORKING = ID + "assistant_robin_toucan_working_header_text";
    static final String ID_USER_MESSAGE = ID + "assistant_robin_user_message_text";
    static final String ID_HISTORY = ID + "assistant_robin_chat_history_list";
    static final String ID_SCROLL_BOTTOM = ID + "assistant_robin_scroll_to_bottom_button";
    // Gemini may ask for a Play Store rating right after a video is ready (in-app review sheet).
    static final String PLAY_STORE = "com.android.vending";
    static final String ID_PLAYER = ID + "assistant_robin_toucan_video_gen_player";
    // Finished chats reopened from the notification may show a thumbnail + Play button instead.
    static final String ID_THUMBNAIL = ID + "assistant_robin_toucan_thumbnail_image_view";
    static final String ID_OPTIONS = ID + "assistant_robin_message_content_actions_options_button";
    // content-desc "Signed in as <name> <email>\nAccount and settings."
    static final String ID_ACCOUNT = ID + "assistant_action_robin_og_account_menu";
    // One-time per-account legal consent for image/file uploads. Never auto-accepted.
    static final String ID_CONSENT_TITLE = ID + "assistant_robin_extensions_consent_title_text";
    // Any Gemini AlertDialog, e.g. "This content was automatically added from another app.
    // Share it with Gemini?" -> handed to the user, never answered by the driver.
    static final String ID_DIALOG_PANEL = ID + "parentPanel";
    static final String DESC_ATTACH = "Add attachments";
    static final String DESC_SEND = "Send";
    static final String DESC_STOP = "Stop generating response";
    static final String DESC_ATTACHED_PICTURE = "Attached picture";
    static final String DESC_LOADER = "Loader"; // upload spinner inside the attachment chip
    static final String TEXT_CREATE_VIDEOS = "Create videos";
    static final String TEXT_VIDEOS_CHIP = "Videos";
    static final String TEXT_SAVE_VIDEO = "Save video";
    // Subtitle under "Create videos" in the attachment sheet once the daily video quota is used
    // ("Bring ideas to life" while quota remains).
    static final String TEXT_LIMIT_PREFIX = "Limit resets";
    // Video-mode control under the message box: content-desc "Aspect ratio, Landscape (16:9)".
    static final String DESC_ASPECT_PREFIX = "Aspect ratio";
    static final String TEXT_LANDSCAPE = "Landscape (16:9)";
    static final String TEXT_PORTRAIT = "Portrait (9:16)";

    interface Pred {
        boolean test(AccessibilityNodeInfo n);
    }

    static Pred id(String full) {
        return n -> full.equals(n.getViewIdResourceName());
    }

    static Pred desc(String d) {
        return n -> n.getContentDescription() != null && d.contentEquals(n.getContentDescription());
    }

    static Pred text(String t) {
        return n -> n.getText() != null && t.contentEquals(n.getText());
    }

    static Pred textStarts(String t) {
        return n -> n.getText() != null && n.getText().toString().startsWith(t);
    }

    static Pred descStarts(String d) {
        return n -> n.getContentDescription() != null && n.getContentDescription().toString().startsWith(d);
    }

    static Pred any(Pred a, Pred b) {
        return n -> a.test(n) || b.test(n);
    }

    private Ui() {}

    /** Roots of every Gemini/Google-app window on the default display. */
    static List<AccessibilityNodeInfo> roots(AccessibilityService s) {
        List<AccessibilityNodeInfo> out = new ArrayList<>();
        List<AccessibilityWindowInfo> windows;
        try {
            windows = s.getWindows();
        } catch (RuntimeException e) {
            return out;
        }
        for (AccessibilityWindowInfo w : windows) {
            AccessibilityNodeInfo root = w.getRoot();
            if (root == null) continue;
            CharSequence pkg = root.getPackageName();
            if (pkg != null && (GSA.contentEquals(pkg) || BARD.contentEquals(pkg))) out.add(root);
        }
        return out;
    }

    static List<AccessibilityNodeInfo> findAll(AccessibilityService s, Pred p) {
        List<AccessibilityNodeInfo> out = new ArrayList<>();
        for (AccessibilityNodeInfo r : roots(s)) walk(r, p, out, 0);
        return out;
    }

    static AccessibilityNodeInfo find(AccessibilityService s, Pred p) {
        List<AccessibilityNodeInfo> all = findAll(s, p);
        return all.isEmpty() ? null : all.get(0);
    }

    private static void walk(AccessibilityNodeInfo n, Pred p, List<AccessibilityNodeInfo> out, int depth) {
        if (n == null || depth > 80) return;
        if (p.test(n)) out.add(n);
        for (int i = 0; i < n.getChildCount(); i++) walk(n.getChild(i), p, out, depth + 1);
    }

    static Rect bounds(AccessibilityNodeInfo n) {
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        return r;
    }

    /** Text dump of all Gemini windows, for debugging selector drift. */
    static String dump(AccessibilityService s) {
        StringBuilder sb = new StringBuilder();
        for (AccessibilityNodeInfo r : roots(s)) {
            sb.append("=== window ").append(r.getWindowId()).append('\n');
            dump(r, sb, 0);
        }
        return sb.toString();
    }

    private static void dump(AccessibilityNodeInfo n, StringBuilder sb, int depth) {
        if (n == null || depth > 80) return;
        String id = n.getViewIdResourceName();
        CharSequence t = n.getText(), d = n.getContentDescription();
        if (id != null || t != null || d != null || n.isClickable()) {
            for (int i = 0; i < depth; i++) sb.append(' ');
            sb.append(id == null ? "-" : id.replace(ID, "@"))
                    .append(" | ").append(t == null ? "" : t)
                    .append(" | ").append(d == null ? "" : d)
                    .append(n.isClickable() ? " | CLICK " : " | ")
                    .append(bounds(n).toShortString()).append('\n');
        }
        for (int i = 0; i < n.getChildCount(); i++) dump(n.getChild(i), sb, depth + 1);
    }
}
