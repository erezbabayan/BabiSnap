package com.babisnap.app;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Durable on-device draft for the 5-second undo window (meetings and BabiTk tasks/notes).
 * Saved when the countdown starts, cleared immediately on Undo or once enqueued.
 * If Android kills the process mid-countdown, {@link #recover(Context)} enqueues the orphaned draft on next app start.
 * Both {@link CalQueue} and {@link BabiTk} deduplicate by client id, so recovery never double-enqueues.
 *
 * A draft saved by this process and not yet cleared/committed is still live: its undo card may be on screen
 * (VoiceActivity runs in its own task, so opening Settings creates MainActivity meanwhile). Recovery never takes a live draft.
 * A draft left by a previous process is orphaned and is recovered at once, however young it is.
 */
final class UndoDraft {
    static final String PREF = "undo_draft";
    static final String KIND_BABITK = "babitk";
    static final String KIND_MEETING = "meeting";

    /** The undo countdown ({@code CardFlow.UNDO_MS}). */
    static final long UNDO_WINDOW_MS = 5_000L;
    /** Safety margin on top of the undo window. */
    static final long RECOVER_MARGIN_MS = 10_000L;
    /** A live draft is never recovered before this age; afterwards it is checked again (the countdown may be paused, e.g. calendar menu). */
    static final long RECOVER_MIN_AGE_MS = UNDO_WINDOW_MS + RECOVER_MARGIN_MS; // 15 s
    /** savedAt further ahead of now than this means the clock moved back a lot: treat as orphaned instead of waiting forever. */
    static final long FUTURE_TOLERANCE_MS = 60_000L;

    /**
     * Id of the draft this process saved and has not cleared or committed yet (null = none).
     * Static, so it is gone after process death: a draft found then is orphaned.
     */
    private static String liveId;

    /** Pure JSON builder for a pending BabiTk undo draft (unit-testable). */
    static String encodeBabiTk(String clientId, String body, long savedAtMs) {
        if (clientId == null || clientId.isEmpty() || body == null || body.isEmpty()) return null;
        if (BabiTkJson.isWhatsAppPayload(body) || BabiTkJson.isCallPayload(body)) return null;
        try {
            return new JSONObject()
                .put("kind", KIND_BABITK)
                .put("id", clientId)
                .put("body", body)
                .put("savedAt", savedAtMs)
                .toString();
        } catch (Exception e) { return null; }
    }

    /** Pure JSON builder for a pending meeting undo draft (unit-testable). */
    static String encodeMeeting(String clientId, String route, JSONObject parsed, String spoken,
                                List<String> emails, List<String> calendarIds, List<String> calendarLabels, long savedAtMs) {
        if (clientId == null || clientId.isEmpty() || parsed == null) return null;
        if (parsed.optBoolean("whatsapp", false) || "whatsapp".equals(parsed.optString("type"))) return null;
        try {
            JSONObject o = new JSONObject()
                .put("kind", KIND_MEETING)
                .put("id", clientId)
                .put("route", CalQueueLogic.ROUTE_DEVICE.equals(route) ? CalQueueLogic.ROUTE_DEVICE : CalQueueLogic.ROUTE_GOOGLE)
                .put("parsed", parsed)
                .put("spoken", spoken == null ? "" : spoken)
                .put("savedAt", savedAtMs);
            if (emails != null && !emails.isEmpty()) {
                JSONArray ea = new JSONArray();
                for (String e : emails) if (e != null && !e.isEmpty()) ea.put(e);
                o.put("emails", ea);
            }
            if (calendarIds != null && !calendarIds.isEmpty()) {
                JSONArray ia = new JSONArray();
                for (String id : calendarIds) ia.put(id == null ? "" : id);
                o.put("calendarIds", ia);
            }
            if (calendarLabels != null && !calendarLabels.isEmpty()) {
                JSONArray la = new JSONArray();
                for (String lb : calendarLabels) la.put(lb == null ? "" : lb);
                o.put("calendarLabels", la);
            }
            return o.toString();
        } catch (Exception e) { return null; }
    }

    /** Pure parsed representation of a persisted draft (unit-testable). */
    static final class Parsed {
        final String kind, id, body, route, spoken;
        final JSONObject parsed;
        final List<String> emails, calendarIds, calendarLabels;

        Parsed(String kind, String id, String body, String route, JSONObject parsed, String spoken,
               List<String> emails, List<String> calendarIds, List<String> calendarLabels) {
            this.kind = kind; this.id = id; this.body = body; this.route = route;
            this.parsed = parsed; this.spoken = spoken;
            this.emails = emails; this.calendarIds = calendarIds; this.calendarLabels = calendarLabels;
        }
    }

    static Parsed decode(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        try {
            JSONObject o = new JSONObject(raw);
            String kind = o.optString("kind", "");
            String id = o.optString("id", "");
            if (id.isEmpty()) return null;
            if (KIND_BABITK.equals(kind)) {
                String body = o.optString("body", "");
                if (body.isEmpty() || BabiTkJson.isWhatsAppPayload(body) || BabiTkJson.isCallPayload(body)) return null;
                return new Parsed(KIND_BABITK, id, body, null, null, null, null, null, null);
            }
            if (KIND_MEETING.equals(kind)) {
                JSONObject p = o.optJSONObject("parsed");
                if (p == null || p.optString("startStr", "").isEmpty()) return null;
                String route = o.optString("route", CalQueueLogic.ROUTE_GOOGLE);
                String spoken = o.optString("spoken", "");
                List<String> emails = readList(o.optJSONArray("emails"));
                List<String> calIds = readList(o.optJSONArray("calendarIds"));
                List<String> calLabels = readList(o.optJSONArray("calendarLabels"));
                return new Parsed(KIND_MEETING, id, null, route, p, spoken, emails, calIds, calLabels);
            }
            return null;
        } catch (Exception e) { return null; }
    }

    private static List<String> readList(JSONArray a) {
        if (a == null || a.length() == 0) return null;
        List<String> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            String s = a.optString(i, "");
            if (!s.isEmpty()) out.add(s);
        }
        return out.isEmpty() ? null : out;
    }

    /** savedAt of a stored draft; 0 when missing, not a number, or unreadable (treated as an old draft). */
    static long savedAtOf(String raw) {
        if (raw == null || raw.isEmpty()) return 0L;
        try {
            Object v = new JSONObject(raw).opt("savedAt");
            if (v instanceof Number) return ((Number) v).longValue();
            if (v instanceof String) {
                try { return Long.parseLong(((String) v).trim()); } catch (NumberFormatException e) { return 0L; }
            }
            return 0L;
        } catch (Exception e) { return 0L; }
    }

    /** Id of a stored draft, or null. */
    static String idOf(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        try {
            String id = new JSONObject(raw).optString("id", "");
            return id.isEmpty() ? null : id;
        } catch (Exception e) { return null; }
    }

    /**
     * Age rule (unit-testable): true once a draft is at least {@link #RECOVER_MIN_AGE_MS} old.
     * Missing/invalid savedAt (&lt;= 0) counts as old. savedAt slightly in the future (small clock change) counts as fresh;
     * savedAt more than {@link #FUTURE_TOLERANCE_MS} in the future counts as old, so the draft is not stuck.
     */
    static boolean shouldRecover(long savedAt, long now) {
        if (savedAt <= 0L) return true;
        if (savedAt > now) return savedAt - now > FUTURE_TOLERANCE_MS;
        return now - savedAt >= RECOVER_MIN_AGE_MS;
    }

    /**
     * Full recovery decision (unit-testable).
     * @param liveInThisProcess the stored draft was saved by this process and not cleared/committed since
     * @return true to enqueue and remove the draft; false to leave it in place
     */
    static boolean shouldRecover(long savedAt, long now, boolean liveInThisProcess) {
        if (!liveInThisProcess) return true; // orphan from a previous process: recover, even if young
        return false; // still owned by the undo card in this process (age is re-checked later only to retry)
    }

    /** Milliseconds until a live draft reaches {@link #RECOVER_MIN_AGE_MS}; used to schedule the next check. */
    static long recheckDelayMs(long savedAt, long now) {
        if (savedAt <= 0L) return RECOVER_MIN_AGE_MS;
        long target = savedAt + RECOVER_MIN_AGE_MS;
        long delay = target - now;
        if (delay < 1_000L) delay = RECOVER_MIN_AGE_MS; // already old (or clock oddities): check again after a full window
        if (delay > RECOVER_MIN_AGE_MS + FUTURE_TOLERANCE_MS) delay = RECOVER_MIN_AGE_MS + FUTURE_TOLERANCE_MS;
        return delay;
    }

    static synchronized void saveBabiTk(Context c, String clientId, String body) {
        String raw = encodeBabiTk(clientId, body, System.currentTimeMillis());
        if (raw != null) {
            Core.prefs(c).edit().putString(PREF, raw).commit();
            liveId = clientId;
        }
    }

    static synchronized void saveMeeting(Context c, String clientId, String route, JSONObject parsed, String spoken,
                                         List<String> emails, List<String> calendarIds, List<String> calendarLabels) {
        String raw = encodeMeeting(clientId, route, parsed, spoken, emails, calendarIds, calendarLabels, System.currentTimeMillis());
        if (raw != null) {
            Core.prefs(c).edit().putString(PREF, raw).commit();
            liveId = clientId;
        }
    }

    static synchronized void clear(Context c) {
        liveId = null;
        Core.prefs(c).edit().remove(PREF).commit();
    }

    private static android.os.Handler recheckHandler;
    private static Runnable recheck;

    /** Recovers an orphaned undo-window draft after process death. A draft still live in this process is left in place. */
    static void recover(Context c) {
        final Context app = c.getApplicationContext();
        final String raw;
        synchronized (UndoDraft.class) {
            raw = Core.prefs(app).getString(PREF, null);
            if (raw == null || raw.isEmpty()) return;
            String id = idOf(raw);
            boolean live = liveId != null && liveId.equals(id);
            long now = System.currentTimeMillis();
            long savedAt = savedAtOf(raw);
            if (!shouldRecover(savedAt, now, live)) {
                // Leave it for the undo card. If the card's activity is destroyed without commit/undo while the process lives,
                // a later check recovers it once it is old enough and no longer live... see recheck: it only recovers when not live.
                scheduleRecheck(app, recheckDelayMs(savedAt, now));
                return;
            }
            Core.prefs(app).edit().remove(PREF).commit();
        }
        Parsed d = decode(raw);
        if (d == null) return;
        if (KIND_BABITK.equals(d.kind)) {
            BabiTk.enqueue(app, d.id, d.body);
        } else if (KIND_MEETING.equals(d.kind)) {
            CalQueue.enqueue(app, d.id, d.route, d.parsed, d.spoken, d.emails, true, d.calendarIds, d.calendarLabels);
        }
    }

    private static synchronized void scheduleRecheck(Context app, long delayMs) {
        try {
            if (recheckHandler == null) recheckHandler = new android.os.Handler(android.os.Looper.getMainLooper());
            if (recheck != null) recheckHandler.removeCallbacks(recheck);
            recheck = () -> recover(app);
            recheckHandler.postDelayed(recheck, delayMs);
        } catch (Throwable ignored) { }
    }

    private UndoDraft() {}
}
