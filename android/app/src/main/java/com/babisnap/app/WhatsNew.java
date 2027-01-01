package com.babisnap.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.graphics.Typeface;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One-time "what's new" dialog after an update, shown from Settings ({@link MainActivity}) only.
 * Never from {@link RecordEntryActivity} or the recording screen. No network, no new permissions.
 *
 * <p>To add notes for a future release, append one {@code NOTES.put("X.YY", NOTES_X_Y)} in the
 * static block of {@link #NOTES} (and the {@code NOTES_X_Y} bullets constant), in release order,
 * keyed by {@code versionName} with no "v" prefix. That map is the single registry:
 * {@link #notesFor(String)} and the cumulative range both read from it. If a version has no
 * entry, it is skipped in the dialog; if the range has no notes at all, nothing is shown and
 * the current version is stored as seen.
 *
 * <p>When the user skipped versions, one dialog lists the notes of every known version newer
 * than the last-seen one, up to and including the installed version, newest first, each under
 * a small heading «גרסה X.YY». A one-version update keeps the previous look: title
 * «מה חדש בגרסה X» and bullets only. 2.50 is the first version that has notes; an upgrade
 * with no last-seen pref (e.g. coming from 2.49 or older) therefore shows known versions
 * from 2.50 up to the installed one.
 *
 * <p>Last-seen version is stored in {@link Core#prefs} under {@link #PREF_SEEN_CODE} /
 * {@link #PREF_SEEN_NAME}. The version is marked seen the moment we decide to show the dialog
 * (before the user taps «הבנתי», and also if they dismiss it or kill the app).
 *
 * <p>Fresh install vs upgrade when no last-seen value is stored:
 * if {@code PackageInfo.lastUpdateTime > firstInstallTime} this is an upgrade; otherwise
 * it is a fresh install and we only store the current version silently.
 */
final class WhatsNew {
    static final String PREF_SEEN_CODE = "whats_new_seen_code";
    static final String PREF_SEEN_NAME = "whats_new_seen_name";
    static final String BTN = "הבנתי";

    /** Release notes for v2.50. Keyed in {@link #NOTES} as {@code "2.50"}. */
    static final String[] NOTES_2_50 = {
        "אפשר לכתוב ליומן גוגל לפי שם: «ביומן משפחה»",
        "וואטסאפ ושיחות עברו להגדרות «חיבורים»",
        "הנחיה קצרה בחלון היומנים"
    };
    /** Release notes for v2.51. Keyed in {@link #NOTES} as {@code "2.51"}. */
    static final String[] NOTES_2_51 = {
        "אחרי כל עדכון יוצג כאן מה חדש"
    };

    /** Release notes for v2.52. Keyed in {@link #NOTES} as {@code "2.52"}. */
    static final String[] NOTES_2_52 = {
        "חלון מה חדש מציג עכשיו גם חידושים שפספסת בגרסאות שדילגת עליהן"
    };

    /** Release notes for v2.53. Keyed in {@link #NOTES} as {@code "2.53"}. */
    static final String[] NOTES_2_53 = {
        "חיפוש איש קשר בוואטסאפ מהיר יותר ולא תוקע את המסך. אם יש שני אנשי קשר באותו שם, תיפתח רשימה לבחירה."
    };

    /** Release notes for v2.54. Keyed in {@link #NOTES} as {@code "2.54"}. */
    static final String[] NOTES_2_54 = {
        "משימה שמזכירה את המילה פגישה, כמו «משימה לתאם פגישה», נשמרת עכשיו כמשימה ולא נכנסת ליומן."
    };

    /** Release notes for v2.55. Keyed in {@link #NOTES} as {@code "2.55"}. */
    static final String[] NOTES_2_55 = {
        "כשאין אינטרנט בזמן הקלטה, מופיעה עכשיו הודעה ברורה עם כפתור «נסה שוב», במקום החלון של Google."
    };

    /** Release notes for v2.56. Keyed in {@link #NOTES} as {@code "2.56"}. */
    static final String[] NOTES_2_56 = {
        "רשימת ״יומנים״ אחת ליומני Google וליומנים שבטלפון: נותנים לכל יומן שם לדיבור, למשל ״משכ\"ל״, ובוחרים ברירת מחדל אחת. כל פגישה נכתבת פעם אחת בלבד."
    };

    /** Release notes for v2.57. Keyed in {@link #NOTES} as {@code "2.57"}. */
    static final String[] NOTES_2_57 = {
        "זימון מוזמנים עובד עכשיו מכל יומן בטלפון, גם מיומן העבודה (Outlook).",
        "האפליקציה מבינה כל ניסוח של זימון: תזמן, תזמין, שלח זימון ועוד."
    };

    /** Release notes for v2.58. Keyed in {@link #NOTES} as {@code "2.58"}. */
    static final String[] NOTES_2_58 = {
        "ההגדרות פשוטות יותר: ״יומן המכשיר״ נמצא עכשיו מתחת ל״יומן Google״, והשורות הכפולות ״יומן״ ו״יעד לפגישות״ הוסרו. כל היומנים וברירת המחדל נבחרים ברשימת ״יומנים״ אחת, וכרטיס הפגישה מציין את שם היומן שאליו היא נרשמת."
    };

    /** Release notes for v2.59. Keyed in {@link #NOTES} as {@code "2.59"}. */
    static final String[] NOTES_2_59 = {
        "תיקון: הכותרת ״יומנים״ בהגדרות מוצגת בשורה אחת, גם בגופן גדול."
    };

    /** Release notes for v2.60. Keyed in {@link #NOTES} as {@code "2.60"}. */
    static final String[] NOTES_2_60 = {
        "פתיחה ופענוח מהירים יותר בהקלטה הראשונה (טעינת הפארסר ובדיקות רקע בלי לעכב את המיקרופון).",
        "אמינות משופרת: פגישות ביומן הטלפון עם בחירת מוזמנים לא נתקעות יותר אם האפליקציה נסגרת באמצע."
    };

    /** Release notes for v2.61. Keyed in {@link #NOTES} as {@code "2.61"}. */
    static final String[] NOTES_2_61 = {
        "תיקון הוספת מוזמנים ביומן Google בבחירת איש קשר",
        "דיוק משופר בפארסר לתאריכים, שעות וטווחי זמן בעברית",
        "שיפור מהירות בטעינת אנשי קשר ושמירת טיוטה בחלון הביטול"
    };

    /** Release notes for v2.62. Keyed in {@link #NOTES} as {@code "2.62"}. */
    static final String[] NOTES_2_62 = {
        "הסבר קצר לסנכרון יומן Outlook ישירות ממסך היומנים",
        "הודעה ברורה עם שלבי הסנכרון כשאין יומן זמין במכשיר"
    };

    /** Release notes for v2.63. Keyed in {@link #NOTES} as {@code "2.63"}. */
    static final String[] NOTES_2_63 = {
        "ביטול בחלון 5 השניות עובד תמיד, גם כשפותחים את ההגדרות",
        "שחזור בטוח של טיוטה שנשארה אחרי סגירה של האפליקציה"
    };

    /** Release notes for v2.64. Keyed in {@link #NOTES} as {@code "2.64"}. */
    static final String[] NOTES_2_64 = {
        "מנוע פענוח הקול עודכן לגרסה חדשה, לשיפור היציבות והאבטחה",
        "כלי הבנייה והבדיקות של האפליקציה עודכנו לגרסאות חדשות"
    };

    /**
     * Ordered registry of versions that have notes, oldest first. This is the single place
     * to edit when a new release should appear in the dialog: add {@code NOTES_X_Y} above
     * and append {@code m.put("X.YY", NOTES_X_Y)} here. Do not add an empty entry for the
     * newest version — {@link WhatsNewTest#highestListedVersionHasNotes()} will fail.
     */
    static final Map<String, String[]> NOTES;
    static {
        LinkedHashMap<String, String[]> m = new LinkedHashMap<>();
        m.put("2.50", NOTES_2_50);
        m.put("2.51", NOTES_2_51);
        m.put("2.52", NOTES_2_52);
        m.put("2.53", NOTES_2_53);
        m.put("2.54", NOTES_2_54);
        m.put("2.55", NOTES_2_55);
        m.put("2.56", NOTES_2_56);
        m.put("2.57", NOTES_2_57);
        m.put("2.58", NOTES_2_58);
        m.put("2.59", NOTES_2_59);
        m.put("2.60", NOTES_2_60);
        m.put("2.61", NOTES_2_61);
        m.put("2.62", NOTES_2_62);
        m.put("2.63", NOTES_2_63);
        m.put("2.64", NOTES_2_64);
        NOTES = Collections.unmodifiableMap(m);
    }

    private static final String[] NONE = new String[0];

    enum Action { SHOW, STORE_SILENT, SKIP }

    /** One version's notes, as shown in the dialog (newest sections first in the list). */
    static final class Section {
        final String version;
        final String[] notes;
        Section(String version, String[] notes) { this.version = version; this.notes = notes; }
    }

    private WhatsNew() {}

    /** Notes for a version name such as {@code "2.50"} or {@code "v2.50"}. Empty if unknown. */
    static String[] notesFor(String versionName) {
        String[] n = NOTES.get(UpdateCheck.clean(versionName));
        return n != null ? n : NONE;
    }

    static String title(String versionName) {
        return title(versionName, 1);
    }

    /** One section keeps «מה חדש בגרסה X»; several sections share the shorter «מה חדש». */
    static String title(String versionName, int sectionCount) {
        if (sectionCount <= 1) return "מה חדש בגרסה " + UpdateCheck.clean(versionName);
        return "מה חדש";
    }

    static String heading(String versionName) {
        return "גרסה " + UpdateCheck.clean(versionName);
    }

    /** True when the APK was updated over a previous install of this package. */
    static boolean isUpgrade(long firstInstallTime, long lastUpdateTime) {
        return lastUpdateTime > firstInstallTime;
    }

    /** Sections to show for the shipping {@link #NOTES} registry. */
    static List<Section> sections(String lastSeenName, String currentName, boolean upgrade) {
        return sections(lastSeenName, currentName, upgrade, NOTES);
    }

    /**
     * Pure range selection. Returns sections newest first, or an empty list when nothing
     * should be shown (fresh install, downgrade, already on this name, or no notes in range).
     *
     * <p>{@code lastSeenName} is the stored last-seen {@code versionName}, or {@code null}
     * if the pref was never written. When it is null, {@code upgrade} distinguishes a
     * first install (show nothing) from an upgrade from a build older than 2.50 (show
     * known versions from 2.50 up to {@code currentName}). When a last-seen name is
     * present, {@code upgrade} is ignored and only versions newer than that name, up to
     * and including the installed one, are included. Versions that are not in {@code known}
     * or have empty notes are skipped.
     */
    static List<Section> sections(String lastSeenName, String currentName, boolean upgrade,
            Map<String, String[]> known) {
        String current = UpdateCheck.clean(currentName);
        if (current.isEmpty() || known == null || known.isEmpty()) return Collections.emptyList();
        String seen = lastSeenName == null ? "" : UpdateCheck.clean(lastSeenName);
        if (seen.isEmpty() && !upgrade) return Collections.emptyList();
        List<Section> out = new ArrayList<>();
        for (Map.Entry<String, String[]> e : known.entrySet()) {
            String v = e.getKey();
            String[] notes = e.getValue();
            if (v == null || notes == null || notes.length == 0) continue;
            if (UpdateCheck.isNewer(v, current)) continue; // v > installed
            if (!seen.isEmpty() && !UpdateCheck.isNewer(v, seen)) continue; // v <= last-seen
            out.add(0, new Section(v, notes)); // known is oldest-first; prepend → newest first
        }
        return out;
    }

    /**
     * Pure decision: show the dialog, store the current version quietly, or do nothing.
     *
     * @param storedCode last-seen {@code versionCode}, or {@code null} if the pref was never written
     * @param currentCode {@code BuildConfig.VERSION_CODE} of the running build
     * @param lastSeenName last-seen {@code versionName}, ignored when {@code storedCode} is null
     * @param currentName {@code BuildConfig.VERSION_NAME} of the running build
     * @param upgrade {@link #isUpgrade(long, long)} — only consulted when {@code storedCode} is null
     */
    static Action decide(Integer storedCode, int currentCode, String lastSeenName, String currentName, boolean upgrade) {
        if (storedCode != null && storedCode == currentCode) return Action.SKIP;
        String seen = storedCode == null ? null : lastSeenName;
        boolean up = storedCode == null ? upgrade : true;
        return sections(seen, currentName, up).isEmpty() ? Action.STORE_SILENT : Action.SHOW;
    }

    /** After Settings has settled, and not on top of a permission prompt. */
    static void maybeShow(Activity a) {
        if (a.isFinishing() || a.isDestroyed()) return;
        SharedPreferences prefs = Core.prefs(a);
        Integer stored = prefs.contains(PREF_SEEN_CODE) ? Integer.valueOf(prefs.getInt(PREF_SEEN_CODE, 0)) : null;
        int code = BuildConfig.VERSION_CODE;
        String name = BuildConfig.VERSION_NAME;
        if (stored != null && stored == code) return;
        long first = 0, last = 0;
        try {
            PackageInfo pi = a.getPackageManager().getPackageInfo(a.getPackageName(), 0);
            first = pi.firstInstallTime;
            last = pi.lastUpdateTime;
        } catch (Exception ignored) {
            // Unreadable install times + no stored value are treated as a fresh install
            // (show nothing) so a new user is never surprised by a changelog.
        }
        String seenName = stored == null ? null : prefs.getString(PREF_SEEN_NAME, null);
        boolean upgrade = stored == null ? isUpgrade(first, last) : true;
        List<Section> secs = sections(seenName, name, upgrade);
        // Mark seen immediately so a second onResume, a back-press, a tap outside,
        // or a process kill cannot show the same version again.
        markSeen(prefs, code, name);
        if (!secs.isEmpty()) show(a, name, secs);
    }

    static void markSeen(SharedPreferences prefs, int versionCode, String versionName) {
        prefs.edit().putInt(PREF_SEEN_CODE, versionCode).putString(PREF_SEEN_NAME, UpdateCheck.clean(versionName)).apply();
    }

    private static void show(Activity a, String currentName, List<Section> sections) {
        float dp = a.getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL); box.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        int p = (int) (22 * dp); box.setPadding(p, (int) (8 * dp), p, 0);
        boolean multi = sections.size() > 1;
        for (int i = 0; i < sections.size(); i++) {
            Section s = sections.get(i);
            if (multi) {
                TextView h = new TextView(a);
                h.setText(heading(s.version));
                h.setTextSize(14f); h.setTextColor(0xFF2A1B7A); h.setTypeface(h.getTypeface(), Typeface.BOLD);
                h.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
                h.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
                LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, -2);
                if (i > 0) hp.topMargin = (int) (12 * dp);
                hp.bottomMargin = (int) (4 * dp);
                box.addView(h, hp);
            }
            TextView m = new TextView(a);
            StringBuilder body = new StringBuilder();
            for (int j = 0; j < s.notes.length; j++) {
                if (j > 0) body.append('\n');
                body.append("• ").append(s.notes[j]);
            }
            m.setText(body);
            m.setTextSize(15.5f); m.setTextColor(0xFF45434F); m.setLineSpacing(0, 1.2f);
            m.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
            m.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
            box.addView(m);
        }
        ScrollView sv = new ScrollView(a);
        sv.addView(box);
        AlertDialog d = new AlertDialog.Builder(a).setTitle(title(currentName, sections.size())).setView(sv)
            .setPositiveButton(BTN, null).create();
        if (d.getWindow() != null) d.getWindow().getDecorView().setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        d.show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(0xFF2A1B7A);
    }
}
