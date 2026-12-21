package com.babisnap.app;

import static org.junit.Assert.*;

import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** Unit tests for the v2.61 audit fixes: Google picker wait, in-memory contacts cache, durable undo draft. */
public class AuditFixesV261Test {
    private static String main(String f) throws Exception {
        return new String(Files.readAllBytes(Path.of("src/main/java/com/babisnap/app/" + f)), StandardCharsets.UTF_8);
    }
    private static String between(String src, String start, String end) {
        int a = src.indexOf(start);
        int b = src.indexOf(end, a + start.length());
        assertTrue(start + " / " + end, a >= 0 && b > a);
        return src.substring(a, b);
    }

    // ---- 1. Google Calendar picker wait (CalQueue.doGoogle) ----
    @Test public void googleWorkerWaitsForPickerEvenWhenEmailsEmptyAndSchedulesRecheck() throws Exception {
        String cal = main("CalQueue.java");
        String g = between(cal, "private Result doGoogle(", "private static String calendarOf(");
        assertFalse("Must not require hasEmails before waiting for picker", g.contains("if (hasEmails && !attendeesReady)"));
        assertTrue(g.contains("CalQueueLogic.waitForPicker(attendeesReady, item.optLong(\"queuedAt\", 0L), nowMs)"));
        assertTrue(g.contains("schedulePickerRecheck(c, id, CalQueueLogic.pickerRecheckDelayMs(item.optLong(\"queuedAt\", 0L), nowMs))"));
        assertTrue(g.contains("o.put(\"status\", \"pending_patch\").put(\"inserted\", true)"));

        String wipe = between(cal, "public static void wipeAll(", "static synchronized JSONArray queue(");
        assertTrue(wipe.contains("wm.cancelUniqueWork(\"cal-picker-\" + id)"));
    }

    // ---- 2. In-memory contacts cache (ContactsCache) ----
    @Test public void contactsCacheSlotHitsWithinTtlAndExpiresAfter() {
        ContactsCache.Slot<String> slot = new ContactsCache.Slot<>(60_000L);
        AtomicInteger loads = new AtomicInteger();
        ContactsCache.Loader<String> loader = () -> {
            int n = loads.incrementAndGet();
            return Arrays.asList("תמרי-" + n, "דני-" + n);
        };

        long t0 = 1_000_000L;
        List<String> first = slot.getOrLoad(t0, loader);
        assertEquals(1, loads.get());
        assertEquals(Arrays.asList("תמרי-1", "דני-1"), first);

        // Mutating caller's copy does not corrupt cached list
        first.clear();
        List<String> second = slot.getOrLoad(t0 + 59_999L, loader);
        assertEquals(1, loads.get());
        assertEquals(Arrays.asList("תמרי-1", "דני-1"), second);

        // Expired at t0 + TTL
        List<String> third = slot.getOrLoad(t0 + 60_000L, loader);
        assertEquals(2, loads.get());
        assertEquals(Arrays.asList("תמרי-2", "דני-2"), third);

        // Clock moved backwards -> treated as expired
        List<String> fourth = slot.getOrLoad(t0 + 50_000L, loader);
        assertEquals(3, loads.get());
        assertEquals(Arrays.asList("תמרי-3", "דני-3"), fourth);

        // Clear invalidates immediately
        slot.clear();
        assertFalse(slot.isFresh(t0 + 50_000L));
        slot.getOrLoad(t0 + 50_001L, loader);
        assertEquals(4, loads.get());
    }

    @Test public void contactsCacheIsRamOnlyAndChecksPermissionBeforePrewarm() throws Exception {
        String src = main("ContactsCache.java");
        assertFalse("Contacts must never be persisted to prefs", src.contains("Core.prefs(") || src.contains("getSharedPreferences("));
        assertFalse("Contacts must never be persisted to disk", src.contains("FileOutputStream"));
        assertTrue(src.contains("Manifest.permission.READ_CONTACTS"));
        assertTrue(src.contains("new Thread("));

        String listen = between(main("VoiceActivity.java"), "private void beginListenUi()", "private void openSettings()");
        assertTrue(listen.contains("ContactsCache.prewarm(getApplicationContext())"));
    }

    // ---- 3. Durable 5s undo-window draft (UndoDraft) ----
    @Test public void undoDraftBabiTkRoundTripAndGuards() {
        String body = BabiTkJson.build("לקנות חלב", "2026-10-23", null, "לקנות חלב מחר", "", "task", "cid-1");
        String raw = UndoDraft.encodeBabiTk("cid-1", body, 1_700_000_000_000L);
        assertNotNull(raw);

        UndoDraft.Parsed p = UndoDraft.decode(raw);
        assertNotNull(p);
        assertEquals(UndoDraft.KIND_BABITK, p.kind);
        assertEquals("cid-1", p.id);
        assertEquals(body, p.body);

        // WhatsApp and call payloads are never persisted as BabiTk drafts
        assertNull(UndoDraft.encodeBabiTk("cid-2", "{\"type\":\"whatsapp\",\"title\":\"x\"}", 1L));
        assertNull(UndoDraft.encodeBabiTk("cid-3", "{\"type\":\"call\",\"title\":\"x\"}", 1L));
        assertNull(UndoDraft.decode("{\"kind\":\"babitk\",\"id\":\"cid-2\",\"body\":\"{\\\"type\\\":\\\"whatsapp\\\"}\"}"));
        assertNull(UndoDraft.decode("not-json"));
        assertNull(UndoDraft.decode(""));
    }

    @Test public void undoDraftMeetingRoundTripForGoogleAndDevice() throws Exception {
        JSONObject parsed = new JSONObject()
            .put("title", "פגישה עם תמרי")
            .put("startStr", "2026-10-23 10:00")
            .put("durationMin", 60)
            .put("allDay", false)
            .put("location", "מודיעין");
        String raw = UndoDraft.encodeMeeting("mid-1", CalQueueLogic.ROUTE_DEVICE, parsed, "פגישה עם תמרי מחר ב-10",
            Collections.singletonList("tamari@example.com"),
            Collections.singletonList("device:7"),
            Collections.singletonList("משכ\"ל"),
            1_700_000_000_000L);
        assertNotNull(raw);

        UndoDraft.Parsed p = UndoDraft.decode(raw);
        assertNotNull(p);
        assertEquals(UndoDraft.KIND_MEETING, p.kind);
        assertEquals("mid-1", p.id);
        assertEquals(CalQueueLogic.ROUTE_DEVICE, p.route);
        assertEquals("2026-10-23 10:00", p.parsed.getString("startStr"));
        assertEquals("פגישה עם תמרי", p.parsed.getString("title"));
        assertEquals(Collections.singletonList("tamari@example.com"), p.emails);
        assertEquals(Collections.singletonList("device:7"), p.calendarIds);
        assertEquals(Collections.singletonList("משכ\"ל"), p.calendarLabels);

        // Missing startStr or WhatsApp parsed object rejected
        assertNull(UndoDraft.encodeMeeting("mid-2", CalQueueLogic.ROUTE_GOOGLE, new JSONObject().put("whatsapp", true), "x", null, null, null, 1L));
        assertNull(UndoDraft.decode("{\"kind\":\"meeting\",\"id\":\"mid-3\",\"parsed\":{\"title\":\"x\"}}"));
    }

    @Test public void undoDraftLifecycleWiredOnStartCancelCommitAndWipe() throws Exception {
        String va = main("VoiceActivity.java");
        String ma = main("MainActivity.java");
        String btk = main("BabiTk.java");

        assertTrue(between(va, "protected void onCreate(Bundle b)", "protected void onNewIntent(").contains("UndoDraft.recover("));
        assertTrue(between(ma, "protected void onCreate(Bundle b)", "protected void onResume(").contains("UndoDraft.recover("));
        assertTrue(between(va, "private void dropDraft()", "protected void onActivityResult").contains("UndoDraft.clear("));
        assertTrue(between(va, "private void enqueueMeeting(", "private final android.os.Handler ui").contains("UndoDraft.clear("));
        assertTrue(between(va, "private void commitPending()", "protected void onStop()").contains("UndoDraft.clear("));
        assertTrue(between(ma, "private void deleteAll()", "private void debugParserTest()").contains("UndoDraft.clear("));
        assertTrue(between(btk, "public static synchronized void enqueue(", "public static int pending(").contains("clientId.equals(o.optString(\"id\"))"));
    }
}
