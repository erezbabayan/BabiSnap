package com.babisnap.app;

import static org.junit.Assert.*;
import org.junit.Test;

public class WhatsNewTest {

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

    @Test public void versionWithoutNotesShowsNothing() {
        assertEquals(0, WhatsNew.notesFor("2.52").length);
        assertEquals(0, WhatsNew.notesFor("2.49").length);
        assertEquals(0, WhatsNew.notesFor("").length);
        assertEquals(0, WhatsNew.notesFor(null).length);
    }

    @Test public void titleUsesCleanVersionName() {
        assertEquals("מה חדש בגרסה 2.50", WhatsNew.title("2.50"));
        assertEquals("מה חדש בגרסה 2.50", WhatsNew.title("v2.50"));
        assertEquals("הבנתי", WhatsNew.BTN);
    }

    @Test public void upgradeWhenLastUpdateIsAfterFirstInstall() {
        assertFalse(WhatsNew.isUpgrade(1000, 1000)); // fresh install
        assertFalse(WhatsNew.isUpgrade(1000, 999));  // clock quirk: not an upgrade
        assertTrue(WhatsNew.isUpgrade(1000, 1001));
        assertTrue(WhatsNew.isUpgrade(1, 2));
    }

    @Test public void alreadySeenCurrentVersionIsSkipped() {
        assertEquals(WhatsNew.Action.SKIP, WhatsNew.decide(63, 63, true, true));
        assertEquals(WhatsNew.Action.SKIP, WhatsNew.decide(63, 63, false, false));
    }

    @Test public void freshInstallWithNoStoredValueStoresSilently() {
        // No pref, firstInstallTime == lastUpdateTime → new user, even if this version has notes.
        assertEquals(WhatsNew.Action.STORE_SILENT, WhatsNew.decide(null, 63, true, false));
        assertEquals(WhatsNew.Action.STORE_SILENT, WhatsNew.decide(null, 63, false, false));
    }

    @Test public void upgradeWithNoStoredValueShowsWhenNotesExist() {
        // Users coming from 2.49 (or earlier) have no pref; lastUpdateTime > firstInstallTime.
        assertEquals(WhatsNew.Action.SHOW, WhatsNew.decide(null, 63, true, true));
        // Same situation but this version has no notes → just record it as seen.
        assertEquals(WhatsNew.Action.STORE_SILENT, WhatsNew.decide(null, 64, false, true));
    }

    @Test public void upgradeFromStoredOlderVersion() {
        assertEquals(WhatsNew.Action.SHOW, WhatsNew.decide(63, 64, true, true));
        assertEquals(WhatsNew.Action.SHOW, WhatsNew.decide(60, 63, true, false)); // upgrade flag unused when pref exists
        assertEquals(WhatsNew.Action.STORE_SILENT, WhatsNew.decide(63, 64, false, true));
    }

    @Test public void downgradeStoresSilently() {
        assertEquals(WhatsNew.Action.STORE_SILENT, WhatsNew.decide(64, 63, true, true));
    }
}
