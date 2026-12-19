package com.babisnap.app;

import static org.junit.Assert.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.Test;

/** Speed + queue reliability: Rhino pre-warm, heartbeat off the main thread, phone-calendar picker re-check. */
public class PerfReliabilityTest {
    private static String text(String path) throws Exception {
        return new String(Files.readAllBytes(Path.of(path)), StandardCharsets.UTF_8);
    }
    private static String main(String f) throws Exception { return text("src/main/java/com/babisnap/app/" + f); }
    private static String between(String src, String start, String end) {
        int a = src.indexOf(start);
        int b = src.indexOf(end, a + start.length());
        assertTrue(start + " / " + end, a >= 0 && b > a);
        return src.substring(a, b);
    }

    // ---- 1. Rhino pre-warm ----
    @Test public void listenScreenPrewarmsParserInBackgroundWithAppContext() throws Exception {
        String listen = between(main("VoiceActivity.java"), "private void beginListenUi()", "private void openSettings()");
        assertTrue(listen.contains("Core.prewarmParser(getApplicationContext())"));
        assertTrue(listen.indexOf("Core.prewarmParser") < listen.indexOf("listen(false)"));

        String warm = between(main("Core.java"), "public static void prewarmParser(", "public static JSONObject parse(");
        assertTrue(warm.contains("new Thread("));
        assertTrue(warm.contains("parser(app)"));
        assertTrue(warm.contains("catch (Throwable ignored)"));
        assertTrue(warm.contains("if (parser != null") );
    }

    @Test public void concurrentParsesOnOneRhinoParserAreSafe() throws Exception {
        HebrewParser p = new HebrewParser(ParserTest.r("Code.gs"));
        String[] texts = {"פגישה עם דני מחר ב-10", "לקנות חלב", "רופא שיניים ביום שלישי בשלוש", "תזכיר לי לשלם ארנונה בעוד שעתיים"};
        String[] expected = new String[texts.length];
        for (int i = 0; i < texts.length; i++) expected[i] = p.parseJson(texts[i], 2026, 12, 19, 6, 60, 10, 0);

        int threads = 6, each = 40;
        List<String> errors = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch start = new CountDownLatch(1), done = new CountDownLatch(threads);
        for (int t = 0; t < threads; t++) {
            final int id = t;
            new Thread(() -> {
                try {
                    start.await();
                    for (int k = 0; k < each; k++) {
                        int i = (id + k) % texts.length;
                        String got = p.parseJson(texts[i], 2026, 12, 19, 6, 60, 10, 0);
                        if (!expected[i].equals(got)) errors.add(texts[i] + " -> " + got);
                    }
                } catch (Throwable e) { errors.add(e.toString()); }
                finally { done.countDown(); }
            }).start();
        }
        start.countDown();
        assertTrue(done.await(60, TimeUnit.SECONDS));
        assertEquals(errors.toString(), 0, errors.size());
    }

    // ---- 2. phone-calendar item waiting for the contact picker ----
    @Test public void pickerRecheckLandsAfterTheWaitWindow() {
        long t0 = 1_000_000L;
        long w = CalQueueLogic.PICKER_WAIT_MS;
        // just queued: wait the whole window (+ slack)
        long d = CalQueueLogic.pickerRecheckDelayMs(t0, t0);
        assertEquals(w + CalQueueLogic.PICKER_RECHECK_SLACK_MS, d);
        assertFalse(CalQueueLogic.waitForPicker(false, t0, t0 + d));
        // 30 s into the picker: only the rest of the window
        d = CalQueueLogic.pickerRecheckDelayMs(t0, t0 + 30_000);
        assertEquals(w - 30_000 + CalQueueLogic.PICKER_RECHECK_SLACK_MS, d);
        assertFalse(CalQueueLogic.waitForPicker(false, t0, t0 + 30_000 + d));
        // already past the window: soon, never negative
        assertEquals(CalQueueLogic.PICKER_RECHECK_SLACK_MS, CalQueueLogic.pickerRecheckDelayMs(t0, t0 + w + 60_000));
    }

    @Test public void waitingDeviceItemSchedulesRecheckInsteadOfBeingAbandoned() throws Exception {
        String dev = between(main("CalQueue.java"), "private Result doDevice(", "private Result doGoogle(");
        String wait = between(dev, "waitForPicker(", "return Result.success();");
        assertTrue(wait.contains("schedulePickerRecheck(c, id, CalQueueLogic.pickerRecheckDelayMs("));
        // fresh read before deciding to wait, so a picker that just finished is not treated as still open
        assertTrue(dev.indexOf("JSONObject fresh = find(c, id);") < dev.indexOf("waitForPicker("));

        String sched = between(main("CalQueue.java"), "private static void schedulePickerRecheck(", "/** Re-kick every");
        assertTrue(sched.contains(".setInitialDelay(delayMs, TimeUnit.MILLISECONDS)"));
        assertTrue(sched.contains("enqueueUniqueWork(\"cal-picker-\" + id"));
        assertFalse(sched.contains("setRequiredNetworkType")); // phone calendar needs no network
    }

    @Test public void finishedPickerRunsNowAndWritesAreSerialized() throws Exception {
        String set = between(main("CalQueue.java"), "public static void setAttendees(", "public static int pending(");
        // REPLACE, not KEEP: a pending delayed run must not hold back the finished picker
        assertTrue(set.contains("kickOne(c, clientId, device, ExistingWorkPolicy.REPLACE)"));
        assertFalse(set.contains("ExistingWorkPolicy.KEEP"));

        String work = between(main("CalQueue.java"), "public Result doWork()", "private Result doDevice(");
        assertTrue(work.contains("synchronized (WRITE_LOCK) { return doWorkLocked(); }"));
    }

    // ---- 3. heartbeat off the main thread ----
    @Test public void heartbeatDoesItsWorkOnABackgroundThread() throws Exception {
        String hb = main("SnapHeartbeat.java");
        String open = between(hb, "static void onAppOpen(Context c)", "private static void checkAndSend(");
        assertTrue(open.contains("c.getApplicationContext()"));
        assertTrue(open.contains("new Thread("));
        assertTrue(open.contains("catch (Throwable ignored)"));
        assertFalse(open.contains("BabiTk.hasToken"));
        assertFalse(open.contains("Core.prefs"));
        assertFalse(open.contains("SnapInstall.id"));
        String bg = hb.substring(hb.indexOf("private static void checkAndSend("));
        assertTrue(bg.contains("BabiTk.hasToken(app)"));
        assertTrue(bg.contains("SnapClient.post("));

        String create = between(main("VoiceActivity.java"), "protected void onCreate(Bundle b)", "protected void onNewIntent(");
        assertTrue(create.contains("SnapHeartbeat.onAppOpen(getApplicationContext())"));
    }
}
