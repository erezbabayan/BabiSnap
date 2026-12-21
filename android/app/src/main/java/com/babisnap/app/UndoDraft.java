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
 */
final class UndoDraft {
    static final String PREF = "undo_draft";
    static final String KIND_BABITK = "babitk";
    static final String KIND_MEETING = "meeting";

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

    static synchronized void saveBabiTk(Context c, String clientId, String body) {
        String raw = encodeBabiTk(clientId, body, System.currentTimeMillis());
        if (raw != null) Core.prefs(c).edit().putString(PREF, raw).commit();
    }

    static synchronized void saveMeeting(Context c, String clientId, String route, JSONObject parsed, String spoken,
                                         List<String> emails, List<String> calendarIds, List<String> calendarLabels) {
        String raw = encodeMeeting(clientId, route, parsed, spoken, emails, calendarIds, calendarLabels, System.currentTimeMillis());
        if (raw != null) Core.prefs(c).edit().putString(PREF, raw).commit();
    }

    static synchronized void clear(Context c) {
        Core.prefs(c).edit().remove(PREF).commit();
    }

    /** Recovers any orphaned undo-window draft after process death and immediately clears storage. */
    static void recover(Context c) {
        final String raw;
        synchronized (UndoDraft.class) {
            raw = Core.prefs(c).getString(PREF, null);
            if (raw == null || raw.isEmpty()) return;
            Core.prefs(c).edit().remove(PREF).commit();
        }
        Parsed d = decode(raw);
        if (d == null) return;
        Context app = c.getApplicationContext();
        if (KIND_BABITK.equals(d.kind)) {
            BabiTk.enqueue(app, d.id, d.body);
        } else if (KIND_MEETING.equals(d.kind)) {
            CalQueue.enqueue(app, d.id, d.route, d.parsed, d.spoken, d.emails, true, d.calendarIds, d.calendarLabels);
        }
    }

    private UndoDraft() {}
}
