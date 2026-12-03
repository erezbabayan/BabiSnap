package com.babisnap.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * One-time "what's new" dialog after an update, shown from Settings ({@link MainActivity}) only.
 * Never from {@link RecordEntryActivity} or the recording screen. No network, no new permissions.
 *
 * <p>To add notes for a future release, add an entry in {@link #notesFor(String)} keyed by
 * {@code BuildConfig.VERSION_NAME} (no "v" prefix, e.g. {@code "2.51"}). If a version has no
 * entry, the dialog is not shown and the current version is stored as seen.
 *
 * <p>Last-seen version is stored in {@link Core#prefs} under {@link #PREF_SEEN_CODE} /
 * {@link #PREF_SEEN_NAME}. The version is marked seen the moment we decide to show the dialog
 * (before the user taps «הבנתי», and also if they dismiss it or kill the app).
 *
 * <p>Fresh install vs upgrade when no last-seen value is stored (every user updating to the
 * first build that includes this feature, and every genuine first install):
 * if {@code PackageInfo.lastUpdateTime > firstInstallTime} this is an upgrade and we show
 * the current version's notes (if any); otherwise it is a fresh install and we only store
 * the current version silently.
 */
final class WhatsNew {
    static final String PREF_SEEN_CODE = "whats_new_seen_code";
    static final String PREF_SEEN_NAME = "whats_new_seen_name";
    static final String BTN = "הבנתי";

    /** Release notes for v2.50. Keyed by {@link #notesFor(String)} as {@code "2.50"}. */
    static final String[] NOTES_2_50 = {
        "אפשר לכתוב ליומן גוגל לפי שם: «ביומן משפחה»",
        "וואטסאפ ושיחות עברו להגדרות «חיבורים»",
        "הנחיה קצרה בחלון היומנים"
    };
    /** Release notes for v2.51. Keyed by {@link #notesFor(String)} as {@code "2.51"}. */
    static final String[] NOTES_2_51 = {
        "אחרי כל עדכון יוצג כאן מה חדש"
    };
    private static final String[] NONE = new String[0];

    enum Action { SHOW, STORE_SILENT, SKIP }

    private WhatsNew() {}

    /**
     * Notes for a version name such as {@code "2.50"} or {@code "v2.50"}. Empty if that
     * version has no text — in that case the dialog must not appear.
     *
     * <p>When preparing a new release, add a branch here (and a {@code NOTES_X_Y} constant)
     * keyed by the new {@code versionName}.
     */
    static String[] notesFor(String versionName) {
        String v = UpdateCheck.clean(versionName);
        if ("2.50".equals(v)) return NOTES_2_50;
        if ("2.51".equals(v)) return NOTES_2_51;
        return NONE;
    }

    static String title(String versionName) {
        return "מה חדש בגרסה " + UpdateCheck.clean(versionName);
    }

    /** True when the APK was updated over a previous install of this package. */
    static boolean isUpgrade(long firstInstallTime, long lastUpdateTime) {
        return lastUpdateTime > firstInstallTime;
    }

    /**
     * Pure decision: show the dialog, store the current version quietly, or do nothing.
     *
     * @param storedCode last-seen {@code versionCode}, or {@code null} if the pref was never written
     * @param currentCode {@code BuildConfig.VERSION_CODE} of the running build
     * @param hasNotes whether {@link #notesFor} returned text for the running version
     * @param upgrade {@link #isUpgrade(long, long)} — only consulted when {@code storedCode} is null
     */
    static Action decide(Integer storedCode, int currentCode, boolean hasNotes, boolean upgrade) {
        if (storedCode != null && storedCode == currentCode) return Action.SKIP;
        boolean considerShow = storedCode == null ? upgrade : storedCode < currentCode;
        if (considerShow && hasNotes) return Action.SHOW;
        return Action.STORE_SILENT;
    }

    /** After Settings has settled, and not on top of a permission prompt. */
    static void maybeShow(Activity a) {
        if (a.isFinishing() || a.isDestroyed()) return;
        SharedPreferences prefs = Core.prefs(a);
        Integer stored = prefs.contains(PREF_SEEN_CODE) ? Integer.valueOf(prefs.getInt(PREF_SEEN_CODE, 0)) : null;
        int code = BuildConfig.VERSION_CODE;
        String name = BuildConfig.VERSION_NAME;
        String[] notes = notesFor(name);
        long first = 0, last = 0;
        try {
            PackageInfo pi = a.getPackageManager().getPackageInfo(a.getPackageName(), 0);
            first = pi.firstInstallTime;
            last = pi.lastUpdateTime;
        } catch (Exception ignored) {
            // Unreadable install times + no stored value are treated as a fresh install
            // (show nothing) so a new user is never surprised by a changelog.
        }
        Action act = decide(stored, code, notes.length > 0, isUpgrade(first, last));
        if (act == Action.SKIP) return;
        // Mark seen immediately so a second onResume, a back-press, a tap outside,
        // or a process kill cannot show the same version again.
        markSeen(prefs, code, name);
        if (act == Action.SHOW) show(a, name, notes);
    }

    static void markSeen(SharedPreferences prefs, int versionCode, String versionName) {
        prefs.edit().putInt(PREF_SEEN_CODE, versionCode).putString(PREF_SEEN_NAME, UpdateCheck.clean(versionName)).apply();
    }

    private static void show(Activity a, String versionName, String[] notes) {
        float dp = a.getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL); box.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        int p = (int) (22 * dp); box.setPadding(p, (int) (8 * dp), p, 0);
        TextView m = new TextView(a);
        StringBuilder body = new StringBuilder();
        for (int i = 0; i < notes.length; i++) {
            if (i > 0) body.append('\n');
            body.append("• ").append(notes[i]);
        }
        m.setText(body);
        m.setTextSize(15.5f); m.setTextColor(0xFF45434F); m.setLineSpacing(0, 1.2f);
        m.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        m.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        box.addView(m);
        AlertDialog d = new AlertDialog.Builder(a).setTitle(title(versionName)).setView(box)
            .setPositiveButton(BTN, null).create();
        if (d.getWindow() != null) d.getWindow().getDecorView().setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        d.show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(0xFF2A1B7A);
    }
}
