package com.babisnap.app;

import static org.junit.Assert.*;

import org.junit.Test;

/** UndoDraft recovery: a draft still live in this process is left alone; an orphan from a previous process is recovered. */
public class UndoDraftRecoverTest {
    private static final long NOW = 1_800_000_000_000L;
    private static final long SEC = 1000L;

    @Test public void thresholdIsUndoWindowPlusTenSeconds() {
        assertEquals(CardFlow.UNDO_MS, UndoDraft.UNDO_WINDOW_MS);
        assertEquals(10 * SEC, UndoDraft.RECOVER_MARGIN_MS);
        assertEquals(15 * SEC, UndoDraft.RECOVER_MIN_AGE_MS);
    }

    @Test public void freshDraftIsNotOldEnough() {
        assertFalse(UndoDraft.shouldRecover(NOW, NOW));
        assertFalse(UndoDraft.shouldRecover(NOW - 2 * SEC, NOW));
        assertFalse(UndoDraft.shouldRecover(NOW - 5 * SEC, NOW)); // end of the undo window
    }

    @Test public void oldDraftIsOldEnough() {
        assertTrue(UndoDraft.shouldRecover(NOW - 15 * SEC, NOW));
        assertTrue(UndoDraft.shouldRecover(NOW - 60 * SEC, NOW));
        assertTrue(UndoDraft.shouldRecover(NOW - 24 * 3600 * SEC, NOW));
    }

    @Test public void boundaryAroundThreshold() {
        assertFalse(UndoDraft.shouldRecover(NOW - (15 * SEC - 1), NOW));
        assertTrue(UndoDraft.shouldRecover(NOW - 15 * SEC, NOW));
        assertTrue(UndoDraft.shouldRecover(NOW - (15 * SEC + 1), NOW));
    }

    @Test public void missingOrInvalidSavedAtCountsAsOld() {
        assertTrue(UndoDraft.shouldRecover(0L, NOW));
        assertTrue(UndoDraft.shouldRecover(-5L, NOW));
        assertEquals(0L, UndoDraft.savedAtOf("{\"kind\":\"babitk\",\"id\":\"a\",\"body\":\"{}\"}"));
        assertEquals(0L, UndoDraft.savedAtOf("{\"savedAt\":\"abc\"}"));
        assertEquals(0L, UndoDraft.savedAtOf("not-json"));
        assertEquals(0L, UndoDraft.savedAtOf(null));
        assertEquals(0L, UndoDraft.savedAtOf(""));
        assertTrue(UndoDraft.shouldRecover(UndoDraft.savedAtOf("{\"kind\":\"meeting\",\"id\":\"m\"}"), NOW));
    }

    @Test public void savedAtIsReadFromStoredDraft() {
        String raw = UndoDraft.encodeBabiTk("cid-1", "{\"type\":\"task\",\"title\":\"x\"}", NOW - 3 * SEC);
        assertNotNull(raw);
        assertEquals(NOW - 3 * SEC, UndoDraft.savedAtOf(raw));
        assertEquals("cid-1", UndoDraft.idOf(raw));
        assertNull(UndoDraft.idOf("not-json"));
    }

    @Test public void futureSavedAt() {
        assertFalse(UndoDraft.shouldRecover(NOW + 5 * SEC, NOW)); // small clock change: fresh
        assertFalse(UndoDraft.shouldRecover(NOW + 60 * SEC, NOW)); // boundary: still tolerated
        assertTrue(UndoDraft.shouldRecover(NOW + 60 * SEC + 1, NOW)); // far future: not stuck forever
        assertTrue(UndoDraft.shouldRecover(NOW + 30L * 24 * 3600 * SEC, NOW));
    }

    @Test public void liveDraftInThisProcessIsNeverRecovered() {
        assertFalse(UndoDraft.shouldRecover(NOW, NOW, true));
        assertFalse(UndoDraft.shouldRecover(NOW - 2 * SEC, NOW, true));
        assertFalse(UndoDraft.shouldRecover(NOW - 60 * SEC, NOW, true)); // countdown paused (calendar menu): still owned by the card
        assertFalse(UndoDraft.shouldRecover(0L, NOW, true));
    }

    @Test public void orphanFromPreviousProcessIsRecoveredEvenIfYoung() {
        assertTrue(UndoDraft.shouldRecover(NOW, NOW, false));
        assertTrue(UndoDraft.shouldRecover(NOW - 2 * SEC, NOW, false));
        assertTrue(UndoDraft.shouldRecover(NOW - 60 * SEC, NOW, false));
        assertTrue(UndoDraft.shouldRecover(0L, NOW, false));
    }

    @Test public void recheckDelayIsBounded() {
        assertEquals(13 * SEC, UndoDraft.recheckDelayMs(NOW - 2 * SEC, NOW));
        assertTrue(UndoDraft.recheckDelayMs(NOW - 60 * SEC, NOW) >= SEC);
        assertTrue(UndoDraft.recheckDelayMs(NOW + 3600 * SEC, NOW) <= UndoDraft.RECOVER_MIN_AGE_MS + UndoDraft.FUTURE_TOLERANCE_MS);
        assertEquals(15 * SEC, UndoDraft.recheckDelayMs(0L, NOW));
    }

    @Test public void recoverUsesLiveOwnerAndAgeHelpersAndClearsLiveOnClear() throws Exception {
        String src = new String(java.nio.file.Files.readAllBytes(
            java.nio.file.Path.of("src/main/java/com/babisnap/app/UndoDraft.java")), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(src.contains("shouldRecover(savedAt, now, live)"));
        int clear = src.indexOf("static synchronized void clear(Context c)");
        assertTrue(clear > 0);
        assertTrue(src.substring(clear, clear + 200).contains("liveId = null"));
    }
}
