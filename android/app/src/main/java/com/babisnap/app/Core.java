package com.babisnap.app;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;

import com.google.android.gms.auth.api.identity.AuthorizationRequest;
import com.google.android.gms.auth.api.identity.Identity;
import com.google.android.gms.common.api.Scope;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collections;

/** Shared app logic: prefs, parser, auth request, Calendar REST calls. */
public final class Core {
    public static final String SCOPE = "https://www.googleapis.com/auth/calendar.events";
    private static HebrewParser parser;

    public static SharedPreferences prefs(Context c) {
        SharedPreferences p = c.getSharedPreferences("babisnap", Context.MODE_PRIVATE);
        if (p.contains("tok")) p.edit().remove("tok").apply(); // 2.1 kept a Google access token here; 2.2 never stores Google tokens
        if (p.contains("preview")) p.edit().remove("preview").apply(); // 2.4: unused 'preview' setting removed
        if (p.contains("wa_recipients")) p.edit().remove("wa_recipients").apply(); // alias list removed; contacts are read live
        return p;
    }
    public static int defaultDuration(Context c) { return prefs(c).getInt("dur", 60); }
    /** Stage-2 invites ('שליחת הזמנות'), default OFF. */
    public static boolean sendInvites(Context c) { return prefs(c).getBoolean("send_invites", false); }
    /**
     * WhatsApp share. On by default since 24.11 (BuildConfig.WHATSAPP_DEFAULT_ON in the product and watest builds).
     * Only a pref that was never saved takes the default; a saved toggle (including an explicit off) always wins.
     */
    public static boolean whatsAppEnabled(Context c) { return whatsAppEnabled(prefs(c)); }
    public static boolean whatsAppEnabled(SharedPreferences p) {
        return p.getBoolean(WhatsAppLogic.PREF_ENABLED, whatsAppDefault());
    }
    public static boolean whatsAppDefault() { return WhatsAppLogic.DEFAULT_ENABLED || BuildConfig.WHATSAPP_DEFAULT_ON; }
    public static WhatsAppLogic.Mode whatsAppMode(Context c) {
        return WhatsAppLogic.mode(prefs(c).getString(WhatsAppLogic.PREF_MODE, WhatsAppLogic.DEFAULT_MODE));
    }

    public static AuthorizationRequest authRequest() {
        return AuthorizationRequest.builder().setRequestedScopes(Collections.singletonList(new Scope(SCOPE))).build();
    }

    /**
     * Calendar events + read-only calendar list. Used ONLY when the user opens «יומנים» in Settings.
     * Everything else (sign-in, recording, queue, sign-out) keeps using {@link #authRequest()} with the old single scope.
     */
    public static AuthorizationRequest authRequestWithList() {
        return AuthorizationRequest.builder().setRequestedScopes(java.util.Arrays.asList(new Scope(SCOPE), new Scope(GCalLogic.SCOPE_LIST))).build();
    }

    public static synchronized HebrewParser parser(Context c) throws Exception {
        if (parser == null) {
            try (InputStream in = c.getAssets().open("parser.js")) { parser = new HebrewParser(read(in)); }
        }
        return parser;
    }

    private static final java.util.concurrent.atomic.AtomicBoolean WARMING = new java.util.concurrent.atomic.AtomicBoolean();

    /**
     * Loads and compiles the JS parser ahead of time, on a low-priority background thread, while the user is still speaking.
     * Without it the first parse after the process starts paid the Rhino load + compile on the UI thread right after speech ended.
     * Does nothing once the parser is loaded. Never throws: a failure here only means the first parse loads it as before.
     * Pass the application context (no Activity reference is kept).
     */
    public static void prewarmParser(Context app) {
        if (parser != null || app == null) return;
        if (!WARMING.compareAndSet(false, true)) return;
        Thread t = new Thread(() -> {
            try { parser(app); } catch (Throwable ignored) {
            } finally { WARMING.set(false); }
        }, "babisnap-parser-warm");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        try { t.start(); } catch (Throwable ignored) { WARMING.set(false); }
    }

    public static JSONObject parse(Context c, String text) throws Exception { return parse(c, text, false); }

    /** @param skipDestStrip true for BabiTk task/note titles, so a word like "ביומן" that is content (not a destination) is kept. */
    public static JSONObject parse(Context c, String text, boolean skipDestStrip) throws Exception {
        java.time.LocalDateTime t = java.time.LocalDateTime.now(ZoneId.of(EventJson.TZ));
        int dow = t.getDayOfWeek().getValue() % 7; // Sunday=0
        return new JSONObject(parser(c).parseJson(text, t.getYear(), t.getMonthValue(), t.getDayOfMonth(), dow, defaultDuration(c),
                t.getHour(), t.getMinute(), skipDestStrip));
    }

    static final String EVENTS = "https://www.googleapis.com/calendar/v3/calendars/primary/events";

    /** Inserts into primary calendar. Returns HTTP code; throws on network error. */
    public static int insertEvent(String token, JSONObject p, String spoken) throws Exception { return insert(token, p, spoken, null).code; }

    static Resp insert(String token, JSONObject p, String spoken) throws Exception { return insert(token, p, spoken, null); }

    static Resp insert(String token, JSONObject p, String spoken, String babisnapId) throws Exception {
        return insert(token, p, spoken, babisnapId, GCalLogic.PRIMARY);
    }

    /** Insert into calendars/{calendarId}/events. «primary» is the same URL as before. */
    static Resp insert(String token, JSONObject p, String spoken, String babisnapId, String calendarId) throws Exception {
        String desc = "נוצר בהכתבה: " + spoken;
        String body = p.optBoolean("allDay", false)
                ? EventJson.buildAllDay(p.getString("title"), p.getString("startStr"), p.optString("location", ""), desc, babisnapId)
                : EventJson.build(p.getString("title"), p.getString("startStr"), p.getInt("durationMin"), p.optString("location", ""), desc, babisnapId);
        return http("POST", GCalLogic.eventsUrl(calendarId), token, body);
    }

    /** id of the event just created (from the insert response), or null. */
    static String eventId(Resp r) {
        try { String id = new JSONObject(r.body).optString("id", ""); return id.isEmpty() ? null : id; } catch (Exception e) { return null; }
    }

    /** Stage-2 invites: adds the attendees and lets Google email them (sendUpdates=all). Same calendar.events scope. */
    static int addAttendees(String token, String eventId, java.util.List<String> emails) throws Exception {
        return addAttendees(token, eventId, emails, GCalLogic.PRIMARY);
    }

    static int addAttendees(String token, String eventId, java.util.List<String> emails, String calendarId) throws Exception {
        String url = GCalLogic.eventsUrl(calendarId) + "/" + java.net.URLEncoder.encode(eventId, "UTF-8") + "?sendUpdates=all";
        return http("PATCH", url, token, EventJson.attendees(emails)).code;
    }

    static final class Resp {
        final int code; final String body, retryAfter;
        Resp(int c, String b) { this(c, b, null); }
        Resp(int c, String b, String ra) { code = c; body = b; retryAfter = ra; }
    }

    /** Bearer token is only ever sent over https, and redirects are never followed (a redirect cannot carry the token elsewhere). */
    static Resp http(String method, String url, String token, String body) throws Exception {
        if (url == null || !url.startsWith("https://")) throw new SecurityException("https only");
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setInstanceFollowRedirects(false);
        h.setUseCaches(false);
        // HttpURLConnection has no PATCH: Google APIs accept POST + X-HTTP-Method-Override
        if ("PATCH".equals(method)) { h.setRequestMethod("POST"); h.setRequestProperty("X-HTTP-Method-Override", "PATCH"); }
        else h.setRequestMethod(method);
        h.setConnectTimeout(15000); h.setReadTimeout(20000);
        h.setRequestProperty("Authorization", "Bearer " + token);
        if (body != null) {
            h.setDoOutput(true);
            h.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream o = h.getOutputStream()) { o.write(body.getBytes(StandardCharsets.UTF_8)); }
        }
        int code = h.getResponseCode();
        InputStream in = code < 400 ? h.getInputStream() : h.getErrorStream();
        String resp = in == null ? "" : read(in);
        String ra = h.getHeaderField("Retry-After");
        h.disconnect();
        return new Resp(code, resp, ra);
    }

    /** Account email = summary of the primary calendar (allowed by calendar.events scope). */
    public static String fetchEmail(String token) throws Exception {
        Resp r = http("GET", "https://www.googleapis.com/calendar/v3/calendars/primary/events?maxResults=1&fields=summary", token, null);
        if (r.code != 200) return null;
        return new JSONObject(r.body).optString("summary", null);
    }

    /** Writable calendars of the account (needs the calendar list scope). null = the call failed; the caller then stays on primary. */
    static java.util.List<GCalLogic.Cal> fetchCalendars(String token) {
        try {
            Resp r = http("GET", "https://www.googleapis.com/calendar/v3/users/me/calendarList?minAccessRole=writer&maxResults=250"
                + "&fields=items(id,summary,summaryOverride,accessRole,primary,deleted)", token, null);
            if (r.code != 200) return null;
            return GCalLogic.parseList(r.body);
        } catch (Exception e) { return null; }
    }

    /** Revokes the Google grant behind an access token (token goes in the POST body, never in a URL). */
    public static void revoke(String token) {
        try {
            HttpURLConnection h = (HttpURLConnection) new URL("https://oauth2.googleapis.com/revoke").openConnection();
            h.setInstanceFollowRedirects(false);
            h.setRequestMethod("POST"); h.setDoOutput(true);
            h.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            try (OutputStream o = h.getOutputStream()) {
                o.write(("token=" + java.net.URLEncoder.encode(token, "UTF-8")).getBytes(StandardCharsets.UTF_8));
            }
            h.getResponseCode(); h.disconnect();
        } catch (Exception ignored) {}
    }

    static String read(InputStream in) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream(); byte[] buf = new byte[8192]; int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        return b.toString("UTF-8");
    }

    static void requestAuth(Activity a, int reqCode, java.util.function.Consumer<String> onToken, java.util.function.Consumer<String> onError) {
        Identity.getAuthorizationClient(a).authorize(authRequest())
            .addOnSuccessListener(res -> {
                if (res.hasResolution()) {
                    try { a.startIntentSenderForResult(res.getPendingIntent().getIntentSender(), reqCode, null, 0, 0, 0, null); }
                    catch (Exception e) { onError.accept(e.toString()); }
                } else onToken.accept(res.getAccessToken());
            })
            .addOnFailureListener(e -> onError.accept(e.toString()));
    }

    static String tokenFromResult(Activity a, android.content.Intent data) throws Exception {
        return Identity.getAuthorizationClient(a).getAuthorizationResultFromIntent(data).getAccessToken();
    }
    private Core() {}
}
