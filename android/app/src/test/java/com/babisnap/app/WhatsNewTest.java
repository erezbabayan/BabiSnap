package com.babisnap.app;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

public class WhatsNewTest {

    private static final String[] A = {"a"};
    private static final String[] B = {"b"};
    private static final String[] C = {"c"};
    private static final String[] D = {"d"};

    /** Fixture: 2.50, 2.51, 2.53 (2.52 missing) plus an empty 2.54 to test a no-note gap. */
    private static Map<String, String[]> known() {
        LinkedHashMap<String, String[]> m = new LinkedHashMap<>();
        m.put("2.50", A);
        m.put("2.51", B);
        m.put("2.53", C);
        m.put("2.54", new String[0]); // listed but no notes
        m.put("2.55", D);
        return m;
    }

    private static List<String> versions(List<WhatsNew.Section> sections) {
        List<String> v = new ArrayList<>();
        for (WhatsNew.Section s : sections) v.add(s.version);
        return v;
    }

    private static List<WhatsNew.Section> range(String seen, String current, boolean upgrade) {
        return WhatsNew.sections(seen, current, upgrade, known());
    }

    @Test public void notesFor250MatchApprovedText() {
        String[] n = WhatsNew.notesFor("2.50");
        assertArrayEquals(new String[]{
            "אפשר לכתוב ליומן גוגל לפי שם: «ביומן משפחה»",
            "וואטסאפ ושיחות עברו להגדרות «חיבורים»",
            "הנחיה קצרה בחלון היומנים"
        }, n);
        assertArrayEquals(n, WhatsNew.notesFor("v2.50"));
        assertArrayEquals(n, WhatsNew.notesFor(" 2.50 "));
        assertSame(WhatsNew.NOTES_2_50, WhatsNew.notesFor("2.50"));
    }

    @Test public void notesFor251MatchApprovedText() {
        String[] n = WhatsNew.notesFor("2.51");
        assertArrayEquals(new String[]{"אחרי כל עדכון יוצג כאן מה חדש"}, n);
        assertArrayEquals(n, WhatsNew.notesFor("v2.51"));
        assertSame(WhatsNew.NOTES_2_51, n);
    }

    @Test public void notesFor252MatchApprovedText() {
        String[] n = WhatsNew.notesFor("2.52");
        assertArrayEquals(new String[]{"חלון מה חדש מציג עכשיו גם חידושים שפספסת בגרסאות שדילגת עליהן"}, n);
        assertArrayEquals(n, WhatsNew.notesFor("v2.52"));
        assertSame(WhatsNew.NOTES_2_52, n);
        // Real registry: 2.52 is the newest entry and comes first when skipping from 2.51.
        assertEquals(List.of("2.52"), versions(WhatsNew.sections("2.51", "2.52", true)));
        assertEquals(List.of("2.52", "2.51", "2.50"), versions(WhatsNew.sections(null, "2.52", true)));
    }

    @Test public void notesFor253MatchApprovedText() {
        String[] n = WhatsNew.notesFor("2.53");
        assertArrayEquals(new String[]{"חיפוש איש קשר בוואטסאפ מהיר יותר ולא תוקע את המסך. אם יש שני אנשי קשר באותו שם, תיפתח רשימה לבחירה."}, n);
        assertArrayEquals(n, WhatsNew.notesFor("v2.53"));
        assertSame(WhatsNew.NOTES_2_53, n);
        assertEquals(List.of("2.53"), versions(WhatsNew.sections("2.52", "2.53", true)));
    }

    @Test public void notesFor254MatchApprovedText() {
        String[] n = WhatsNew.notesFor("2.54");
        assertArrayEquals(new String[]{"משימה שמזכירה את המילה פגישה, כמו «משימה לתאם פגישה», נשמרת עכשיו כמשימה ולא נכנסת ליומן."}, n);
        assertArrayEquals(n, WhatsNew.notesFor("v2.54"));
        assertSame(WhatsNew.NOTES_2_54, n);
        assertEquals(List.of("2.54"), versions(WhatsNew.sections("2.53", "2.54", true)));
    }

    @Test public void notesFor255MatchApprovedText() {
        String[] n = WhatsNew.notesFor("2.55");
        assertArrayEquals(new String[]{"כשאין אינטרנט בזמן הקלטה, מופיעה עכשיו הודעה ברורה עם כפתור «נסה שוב», במקום החלון של Google."}, n);
        assertArrayEquals(n, WhatsNew.notesFor("v2.55"));
        assertSame(WhatsNew.NOTES_2_55, n);
        assertEquals(List.of("2.55"), versions(WhatsNew.sections("2.54", "2.55", true)));
    }

    @Test public void notesFor256MatchApprovedText() {
        String[] n = WhatsNew.notesFor("2.56");
        assertArrayEquals(new String[]{"רשימת ״יומנים״ אחת ליומני Google וליומנים שבטלפון: נותנים לכל יומן שם לדיבור, למשל ״משכ\"ל״, ובוחרים ברירת מחדל אחת. כל פגישה נכתבת פעם אחת בלבד."}, n);
        assertArrayEquals(n, WhatsNew.notesFor("v2.56"));
        assertSame(WhatsNew.NOTES_2_56, n);
        assertEquals(List.of("2.56"), versions(WhatsNew.sections("2.55", "2.56", true)));
    }

    @Test public void notesFor257MatchApprovedText() {
        String[] n = WhatsNew.notesFor("2.57");
        assertArrayEquals(new String[]{
            "זימון מוזמנים עובד עכשיו מכל יומן בטלפון, גם מיומן העבודה (Outlook).",
            "האפליקציה מבינה כל ניסוח של זימון: תזמן, תזמין, שלח זימון ועוד."
        }, n);
        assertArrayEquals(n, WhatsNew.notesFor("v2.57"));
        assertSame(WhatsNew.NOTES_2_57, n);
        assertEquals(List.of("2.57"), versions(WhatsNew.sections("2.56", "2.57", true)));
    }

    @Test public void notesFor258MatchApprovedText() {
        String[] n = WhatsNew.notesFor("2.58");
        assertArrayEquals(new String[]{
            "ההגדרות פשוטות יותר: ״יומן המכשיר״ נמצא עכשיו מתחת ל״יומן Google״, והשורות הכפולות ״יומן״ ו״יעד לפגישות״ הוסרו. כל היומנים וברירת המחדל נבחרים ברשימת ״יומנים״ אחת, וכרטיס הפגישה מציין את שם היומן שאליו היא נרשמת."
        }, n);
        assertArrayEquals(n, WhatsNew.notesFor("v2.58"));
        assertSame(WhatsNew.NOTES_2_58, n);
        assertEquals(List.of("2.58"), versions(WhatsNew.sections("2.57", "2.58", true)));
    }

    @Test public void notesFor259MatchApprovedText() {
        String[] n = WhatsNew.notesFor("2.59");
        assertArrayEquals(new String[]{
            "תיקון: הכותרת ״יומנים״ בהגדרות מוצגת בשורה אחת, גם בגופן גדול."
        }, n);
        assertArrayEquals(n, WhatsNew.notesFor("v2.59"));
        assertSame(WhatsNew.NOTES_2_59, n);
        assertEquals(List.of("2.59"), versions(WhatsNew.sections("2.58", "2.59", true)));
    }

    @Test public void notesFor260MatchApprovedText() {
        String[] n = WhatsNew.notesFor("2.60");
        assertArrayEquals(new String[]{
            "פתיחה ופענוח מהירים יותר בהקלטה הראשונה (טעינת הפארסר ובדיקות רקע בלי לעכב את המיקרופון).",
            "אמינות משופרת: פגישות ביומן הטלפון עם בחירת מוזמנים לא נתקעות יותר אם האפליקציה נסגרת באמצע."
        }, n);
        assertArrayEquals(n, WhatsNew.notesFor("v2.60"));
        assertSame(WhatsNew.NOTES_2_60, n);
        assertEquals(List.of("2.60"), versions(WhatsNew.sections("2.59", "2.60", true)));
    }

    @Test public void notesFor261MatchApprovedText() {
        String[] n = WhatsNew.notesFor("2.61");
        assertArrayEquals(new String[]{
        "תיקון הוספת מוזמנים ביומן Google בבחירת איש קשר",
        "דיוק משופר בפארסר לתאריכים, שעות וטווחי זמן בעברית",
        "שיפור מהירות בטעינת אנשי קשר ושמירת טיוטה בחלון הביטול"
        }, n);
        assertArrayEquals(n, WhatsNew.notesFor("v2.61"));
        assertSame(WhatsNew.NOTES_2_61, n);
        assertEquals(List.of("2.61"), versions(WhatsNew.sections("2.60", "2.61", true)));
    }

    @Test public void notesFor262MatchApprovedText() {
        String[] n = WhatsNew.notesFor("2.62");
        assertArrayEquals(new String[]{
        "הסבר קצר לסנכרון יומן Outlook ישירות ממסך היומנים",
        "הודעה ברורה עם שלבי הסנכרון כשאין יומן זמין במכשיר"
        }, n);
        assertArrayEquals(n, WhatsNew.notesFor("v2.62"));
        assertSame(WhatsNew.NOTES_2_62, n);
        assertEquals(List.of("2.62"), versions(WhatsNew.sections("2.61", "2.62", true)));
    }

    @Test public void notesFor263MatchApprovedText() {
        String[] n = WhatsNew.notesFor("2.63");
        assertArrayEquals(new String[]{
        "ביטול בחלון 5 השניות עובד תמיד, גם כשפותחים את ההגדרות",
        "שחזור בטוח של טיוטה שנשארה אחרי סגירה של האפליקציה"
        }, n);
        assertArrayEquals(n, WhatsNew.notesFor("v2.63"));
        assertSame(WhatsNew.NOTES_2_63, n);
        assertEquals(List.of("2.63"), versions(WhatsNew.sections("2.62", "2.63", true)));
    }

    @Test public void notesFor264MatchApprovedText() {
        String[] n = WhatsNew.notesFor("2.64");
        assertArrayEquals(new String[]{
        "מנוע פענוח הקול עודכן לגרסה חדשה, לשיפור היציבות והאבטחה",
        "כלי הבנייה והבדיקות של האפליקציה עודכנו לגרסאות חדשות"
        }, n);
        assertArrayEquals(n, WhatsNew.notesFor("v2.64"));
        assertSame(WhatsNew.NOTES_2_64, n);
        assertEquals(List.of("2.64"), versions(WhatsNew.sections("2.63", "2.64", true)));
    }

    @Test public void versionWithoutNotesShowsNothing() {
        assertEquals(0, WhatsNew.notesFor("2.65").length);
        assertEquals(0, WhatsNew.notesFor("2.49").length);
        assertEquals(0, WhatsNew.notesFor("").length);
        assertEquals(0, WhatsNew.notesFor(null).length);
    }

    @Test public void titleUsesCleanVersionName() {
        assertEquals("מה חדש בגרסה 2.50", WhatsNew.title("2.50"));
        assertEquals("מה חדש בגרסה 2.50", WhatsNew.title("v2.50"));
        assertEquals("מה חדש בגרסה 2.51", WhatsNew.title("2.51", 1));
        assertEquals("מה חדש", WhatsNew.title("2.51", 2));
        assertEquals("גרסה 2.50", WhatsNew.heading("v2.50"));
        assertEquals("הבנתי", WhatsNew.BTN);
    }

    @Test public void upgradeWhenLastUpdateIsAfterFirstInstall() {
        assertFalse(WhatsNew.isUpgrade(1000, 1000)); // fresh install
        assertFalse(WhatsNew.isUpgrade(1000, 999));  // clock quirk: not an upgrade
        assertTrue(WhatsNew.isUpgrade(1000, 1001));
        assertTrue(WhatsNew.isUpgrade(1, 2));
    }

    @Test public void skippedVersionsAreNewestFirst() {
        assertEquals(List.of("2.55", "2.53", "2.51"), versions(range("2.50", "2.55", true)));
        assertArrayEquals(D, range("2.50", "2.55", true).get(0).notes);
        assertArrayEquals(C, range("2.50", "2.55", true).get(1).notes);
        assertArrayEquals(B, range("2.50", "2.55", true).get(2).notes);
    }

    @Test public void oneVersionUpdateShowsOnlyThatVersion() {
        List<WhatsNew.Section> s = range("2.50", "2.51", true);
        assertEquals(List.of("2.51"), versions(s));
        assertArrayEquals(B, s.get(0).notes);
        assertEquals(List.of("2.51"), versions(WhatsNew.sections("2.50", "2.51", true))); // real registry
    }

    @Test public void alreadyOnThisVersionShowsNothing() {
        assertTrue(range("2.51", "2.51", true).isEmpty());
        assertTrue(range("2.55", "2.55", false).isEmpty());
    }

    @Test public void downgradeShowsNothing() {
        assertTrue(range("2.55", "2.51", true).isEmpty());
        assertTrue(range("2.51", "2.50", true).isEmpty());
        assertTrue(WhatsNew.sections("2.51", "2.50", true).isEmpty());
    }

    @Test public void unknownOrEmptyVersionsInBetweenAreSkipped() {
        // 2.52 is absent from the map; 2.54 is listed with empty notes.
        assertEquals(List.of("2.53", "2.51"), versions(range("2.50", "2.53", true)));
        assertEquals(List.of("2.53"), versions(range("2.51", "2.54", true)));
        assertEquals(List.of("2.55", "2.53"), versions(range("2.51", "2.55", true)));
    }

    @Test public void freshInstallShowsNothing() {
        assertTrue(range(null, "2.55", false).isEmpty());
        assertTrue(range("", "2.51", false).isEmpty());
        assertTrue(WhatsNew.sections(null, "2.51", false).isEmpty());
    }

    @Test public void upgradeWithNoLastSeenShowsFromFirstKnownUpToInstalled() {
        // Coming from 2.49 (or older): no pref, treated as an upgrade. 2.50 is the first with notes.
        assertEquals(List.of("2.51", "2.50"), versions(range(null, "2.51", true)));
        assertEquals(List.of("2.53", "2.51", "2.50"), versions(range(null, "2.53", true)));
        assertEquals(List.of("2.50"), versions(range(null, "2.50", true)));
        assertEquals(List.of("2.51", "2.50"), versions(WhatsNew.sections(null, "2.51", true)));
    }

    @Test public void noNotesInRangeShowsNothing() {
        assertTrue(range("2.55", "2.60", true).isEmpty()); // current is past the last known notes
        assertTrue(range("2.53", "2.54", true).isEmpty()); // only the empty 2.54 sits in the range
        LinkedHashMap<String, String[]> laterOnly = new LinkedHashMap<>();
        laterOnly.put("2.50", A);
        assertTrue(WhatsNew.sections("2.50", "2.52", true, laterOnly).isEmpty());
    }

    @Test public void rangeIgnoresVersionsNewerThanInstalled() {
        assertEquals(List.of("2.51", "2.50"), versions(range(null, "2.51", true)));
        assertFalse(versions(range(null, "2.51", true)).contains("2.53"));
    }

    @Test public void alreadySeenCurrentVersionIsSkipped() {
        assertEquals(WhatsNew.Action.SKIP, WhatsNew.decide(63, 63, "2.50", "2.50", true));
        assertEquals(WhatsNew.Action.SKIP, WhatsNew.decide(64, 64, "2.51", "2.51", false));
    }

    @Test public void freshInstallWithNoStoredValueStoresSilently() {
        assertEquals(WhatsNew.Action.STORE_SILENT, WhatsNew.decide(null, 64, null, "2.51", false));
        assertEquals(WhatsNew.Action.STORE_SILENT, WhatsNew.decide(null, 63, null, "2.50", false));
    }

    @Test public void upgradeWithNoStoredValueShowsKnownNotes() {
        // Users coming from 2.49 (or earlier) have no pref; lastUpdateTime > firstInstallTime.
        assertEquals(WhatsNew.Action.SHOW, WhatsNew.decide(null, 63, null, "2.50", true));
        assertEquals(WhatsNew.Action.SHOW, WhatsNew.decide(null, 64, null, "2.51", true));
        // Installed version older than the first known notes → nothing to show.
        assertEquals(WhatsNew.Action.STORE_SILENT, WhatsNew.decide(null, 60, null, "2.49", true));
    }

    @Test public void upgradeFromStoredOlderVersion() {
        assertEquals(WhatsNew.Action.SHOW, WhatsNew.decide(63, 64, "2.50", "2.51", true));
        assertEquals(WhatsNew.Action.SHOW, WhatsNew.decide(60, 63, "2.49", "2.50", false)); // upgrade flag unused when pref exists
        // Current name has no notes of its own, but a skipped version in between does.
        assertEquals(WhatsNew.Action.SHOW, WhatsNew.decide(63, 70, "2.50", "2.65", true));
    }

    @Test public void downgradeStoresSilently() {
        assertEquals(WhatsNew.Action.STORE_SILENT, WhatsNew.decide(64, 63, "2.51", "2.50", true));
    }

    /**
     * BuildConfig-independent guard: the newest entry in {@link WhatsNew#NOTES} must have
     * notes. Not a CI check on {@code BuildConfig.VERSION_NAME}.
     */
    @Test public void highestListedVersionHasNotes() {
        assertFalse("NOTES registry must not be empty", WhatsNew.NOTES.isEmpty());
        String last = null;
        for (String v : WhatsNew.NOTES.keySet()) last = v;
        String[] notes = WhatsNew.NOTES.get(last);
        assertNotNull("highest listed version " + last + " is missing from the map", notes);
        assertTrue("highest listed version " + last + " must have notes", notes.length > 0);
        assertArrayEquals(notes, WhatsNew.notesFor(last));
    }
}
