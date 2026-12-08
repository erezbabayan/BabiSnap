package com.babisnap.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Several Google calendars (pure logic, unit-tested; no Android types).
 *
 * Today every meeting goes to the primary calendar. This class decides what changes only when the user
 * opened «יומנים» and chose something else; with nothing chosen {@link #FEATURE_AVAILABLE} code paths are never entered.
 * Routing never touches the day/time parser: it only removes «ביומן עבודה» style words from the text
 * before the existing classifier and parser see it.
 */
public final class GCalLogic {
    /** One build-level switch. false = the whole feature is off and behaviour is exactly the old one. */
    public static final boolean FEATURE_AVAILABLE = true;

    /** The Calendar API id (and the id stored in queue items) of the signed-in account's primary calendar. */
    public static final String PRIMARY = "primary";
    public static final String PRIMARY_LABEL = "ראשי";

    /** Extra OAuth scope, requested only when the user opens the calendar list. */
    public static final String SCOPE_LIST = "https://www.googleapis.com/auth/calendar.calendarlist.readonly";

    /** A Google calendar the user can write to. */
    public static final class Cal {
        public final String id;      // "primary" for the account's primary calendar
        public final String name;    // Google name (summaryOverride wins over summary)
        public final String alias;   // optional short name chosen by the user, "" when none
        public final boolean primary;
        public Cal(String id, String name, String alias, boolean primary) {
            this.id = id; this.name = name == null ? "" : name; this.alias = alias == null ? "" : alias; this.primary = primary;
        }
        public Cal withAlias(String a) { return new Cal(id, name, a, primary); }
        /** What the UI shows: alias, else «ראשי» for the primary calendar, else Google's name. */
        public String label() {
            if (!alias.isEmpty()) return alias;
            if (primary) return PRIMARY_LABEL;
            return name.isEmpty() ? id : name;
        }
        @Override public boolean equals(Object o) { return o instanceof Cal && ((Cal) o).id.equals(id); }
        @Override public int hashCode() { return id.hashCode(); }
    }

    // ---------------------------------------------------------------- calendar list

    /** calendarList.list response → writable calendars only (owner / writer). Read-only, free/busy and deleted ones are dropped. */
    public static List<Cal> parseList(String json) {
        List<Cal> out = new ArrayList<>();
        try {
            JSONArray items = new JSONObject(json).optJSONArray("items");
            if (items == null) return out;
            Set<String> seen = new LinkedHashSet<>();
            for (int i = 0; i < items.length(); i++) {
                JSONObject o = items.optJSONObject(i);
                if (o == null || o.optBoolean("deleted", false)) continue;
                String role = o.optString("accessRole", "");
                if (!"owner".equals(role) && !"writer".equals(role)) continue;
                String rawId = o.optString("id", "");
                if (rawId.isEmpty()) continue;
                boolean primary = o.optBoolean("primary", false);
                String id = primary ? PRIMARY : rawId;
                if (!seen.add(id)) continue;
                String name = o.optString("summaryOverride", "");
                if (name.isEmpty()) name = o.optString("summary", "");
                out.add(new Cal(id, name, "", primary));
            }
        } catch (Exception ignored) { out.clear(); }
        // primary first, then the Google order
        List<Cal> sorted = new ArrayList<>();
        for (Cal c : out) if (c.primary) sorted.add(c);
        for (Cal c : out) if (!c.primary) sorted.add(c);
        return sorted;
    }

    public static String toCache(List<Cal> cals) {
        JSONArray a = new JSONArray();
        try {
            for (Cal c : cals) a.put(new JSONObject().put("id", c.id).put("name", c.name).put("primary", c.primary));
        } catch (Exception ignored) { }
        return a.toString();
    }

    public static List<Cal> fromCache(String json) {
        List<Cal> out = new ArrayList<>();
        if (json == null || json.isEmpty()) return out;
        try {
            JSONArray a = new JSONArray(json);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null || o.optString("id").isEmpty()) continue;
                out.add(new Cal(o.optString("id"), o.optString("name"), "", o.optBoolean("primary")));
            }
        } catch (Exception ignored) { out.clear(); }
        return out;
    }

    /** Applies the user's short names (id → alias) to a list. */
    public static List<Cal> withAliases(List<Cal> all, Map<String, String> aliases) {
        List<Cal> out = new ArrayList<>();
        for (Cal c : all) {
            String a = aliases == null ? null : aliases.get(c.id);
            out.add(a == null ? c : c.withAlias(a.trim()));
        }
        return out;
    }

    // ---------------------------------------------------------------- selection (what the user chose)

    /**
     * Calendars available for recordings: the checked ones that still exist (deleted ones drop out silently),
     * always including the default one. The default is first. Empty list = nothing usable → caller stays on primary.
     */
    public static List<Cal> enabled(List<Cal> all, Set<String> checkedIds, String defaultId) {
        List<Cal> out = new ArrayList<>();
        Cal def = defaultOf(all, defaultId);
        if (def == null) return out;
        out.add(def);
        for (Cal c : all) if (!c.equals(def) && checkedIds != null && checkedIds.contains(c.id)) out.add(c);
        return out;
    }

    /** The default calendar: the chosen one when it still exists, otherwise primary, otherwise null. */
    public static Cal defaultOf(List<Cal> all, String defaultId) {
        Cal primary = null;
        for (Cal c : all) {
            if (c.id.equals(defaultId)) return c;
            if (c.primary) primary = c;
        }
        return primary;
    }

    /** Is anything chosen beyond today's behaviour (primary only)? Without this nothing changes anywhere. */
    public static boolean customised(List<Cal> enabled, Cal def) {
        return FEATURE_AVAILABLE && def != null && (enabled.size() > 1 || !def.primary);
    }

    /** Settings link text: «ראשי» or «עבודה +2» (+N = extra enabled calendars). */
    public static String rowSummary(List<Cal> enabled, Cal def) {
        String base = def == null ? PRIMARY_LABEL : def.label();
        int extra = Math.max(0, enabled.size() - 1);
        return extra > 0 ? base + " +" + extra : base;
    }

    /** Unchecking the default makes primary the default again (the default can never be unchecked silently). */
    public static String defaultAfterUncheck(String uncheckedId, String defaultId, String primaryId) {
        return uncheckedId != null && uncheckedId.equals(defaultId) ? primaryId : defaultId;
    }

    // ---------------------------------------------------------------- routing words

    /** Result of reading «ביומן X» out of a sentence. */
    public static final class Routing {
        /** The text for the classifier/parser: calendar names removed, the word «ביומן» kept. Equal to the input when nothing matched. */
        public final String text;
        /** Calendars named unambiguously, in spoken order, without duplicates. */
        public final List<Cal> targets;
        /** Name phrases that fit more than one enabled calendar: the card asks which one. */
        public final List<List<Cal>> ambiguous;
        public final boolean matched;
        Routing(String text, List<Cal> targets, List<List<Cal>> ambiguous, boolean matched) {
            this.text = text; this.targets = targets; this.ambiguous = ambiguous; this.matched = matched;
        }
        public static Routing none(String text) {
            return new Routing(text, Collections.<Cal>emptyList(), Collections.<List<Cal>>emptyList(), false);
        }
    }

    /** «יומן», «ביומן», «ליומן», «וביומן», also «ב-יומן». */
    private static boolean isCalendarWord(String tok) {
        String t = stripEdge(tok);
        return t.matches("ו?[בל]?-?יומן");
    }
    private static String stripEdge(String s) { return s.replaceAll("^[\\s,.;:!?\"'״׳]+|[\\s,.;:!?\"'״׳]+$", ""); }

    /** Lower-case, no niqqud, punctuation → space, single spaces. */
    public static String normalize(String s) {
        if (s == null) return "";
        String t = s.replaceAll("[\\u0591-\\u05C7]", "").toLowerCase(java.util.Locale.ROOT);
        // geresh / gershayim inside a word (משכ"ל, משכ״ל, צ'ק) are dropped, so «משכל» and «משכ"ל» are the same name
        t = t.replaceAll("(?<=\\p{L})[\"'\\u05F3\\u05F4\\u201C\\u201D\\u2018\\u2019](?=\\p{L})", "");
        t = t.replaceAll("[\\p{Punct}\\u05BE\\u05F3\\u05F4\\u201C\\u201D\\u2018\\u2019\\u2013\\u2014]", " ");
        return t.replaceAll("\\s+", " ").trim();
    }

    /** Names a calendar answers to: its alias, its Google name, and «ראשי» for the primary one. */
    static Set<String> names(Cal c) {
        Set<String> n = new LinkedHashSet<>();
        if (!c.alias.isEmpty()) n.add(normalize(c.alias));
        if (!c.name.isEmpty()) n.add(normalize(c.name));
        if (c.primary) n.add(normalize(PRIMARY_LABEL));
        n.remove("");
        return n;
    }

    /** Calendars whose name equals the spoken phrase (also with a leading ה: «העבודה»). */
    static List<Cal> match(String phrase, List<Cal> cals) {
        String p = normalize(phrase);
        List<Cal> out = new ArrayList<>();
        if (p.isEmpty()) return out;
        String noHe = p.length() > 2 && p.startsWith("ה") ? p.substring(1) : null;
        for (Cal c : cals) {
            Set<String> n = names(c);
            if (n.contains(p) || (noHe != null && n.contains(noHe))) out.add(c);
        }
        return out;
    }

    private static final int MAX_NAME_WORDS = 4;

    /**
     * «פגישה ביומן עבודה מחר בעשר» → target «עבודה», text «פגישה ביומן מחר בעשר».
     * «ביומן עבודה ומשפחה» → two targets. A name that fits none of {@code enabled} leaves the text untouched
     * (default calendar, nothing fails). Words are matched whole; only names of enabled calendars are ever consumed.
     */
    public static Routing route(String text, List<Cal> enabled) {
        if (text == null || text.trim().isEmpty() || enabled == null || enabled.isEmpty()) return Routing.none(text == null ? "" : text);
        String[] tok = text.trim().split("\\s+");
        for (int i = 0; i < tok.length; i++) {
            if (!isCalendarWord(tok[i])) continue;
            List<Cal> targets = new ArrayList<>();
            List<List<Cal>> amb = new ArrayList<>();
            int end = consumeNames(tok, i + 1, enabled, targets, amb);
            if (end < 0) continue;
            StringBuilder b = new StringBuilder();
            for (int k = 0; k < i; k++) b.append(tok[k]).append(' ');
            b.append(tok[i]);
            for (int k = end; k < tok.length; k++) b.append(' ').append(tok[k]);
            return new Routing(b.toString(), targets, amb, true);
        }
        return Routing.none(text);
    }

    /** Reads «name [ו name]… [וביומן name]…» from {@code from}. Returns the index after the last consumed word, or -1 when no name matched. */
    private static int consumeNames(String[] tok, int from, List<Cal> enabled, List<Cal> targets, List<List<Cal>> amb) {
        int j = from, last = -1;
        boolean first = true;
        while (j < tok.length) {
            int s = j;
            if (!first) {
                // separators: «ו» alone, «וגם», «גם», or «וביומן»/«ו-ביומן» again
                String t = stripEdge(tok[s]);
                if (t.equals("ו") || t.equals("וגם") || t.equals("גם")) s++;
                else if (isCalendarWord(tok[s]) && t.startsWith("ו")) s++;
            }
            if (s < tok.length && stripEdge(tok[s]).equals("של")) s++;
            int used = 0; List<Cal> hit = null;
            for (int n = Math.min(MAX_NAME_WORDS, tok.length - s); n >= 1 && hit == null; n--) {
                String phrase = join(tok, s, n);
                List<Cal> m = match(phrase, enabled);
                if (m.isEmpty() && !first && n >= 1 && stripEdge(tok[s]).startsWith("ו") && stripEdge(tok[s]).length() > 2) {
                    // «ומשפחה»: the ו belongs to the conjunction, not to the name (exact name first, as above)
                    String stripped = stripEdge(tok[s]).substring(1) + (n > 1 ? " " + join(tok, s + 1, n - 1) : "");
                    m = match(stripped, enabled);
                }
                if (!m.isEmpty()) { hit = m; used = n; }
            }
            if (hit == null) break;
            if (hit.size() == 1) { if (!targets.contains(hit.get(0))) targets.add(hit.get(0)); }
            else amb.add(hit);
            j = s + used; last = j; first = false;
        }
        return last;
    }

    private static String join(String[] t, int from, int n) {
        StringBuilder b = new StringBuilder();
        for (int k = from; k < from + n && k < t.length; k++) { if (b.length() > 0) b.append(' '); b.append(t[k]); }
        return b.toString();
    }

    // ---------------------------------------------------------------- targets for one recording

    /**
     * The calendars one meeting is written to. {@code chosen} = names found in the sentence (or picked on the card).
     * Nothing named / nothing usable → the default calendar. Never empty.
     */
    public static List<Cal> targetsFor(List<Cal> chosen, Cal def) {
        List<Cal> out = new ArrayList<>();
        if (chosen != null) for (Cal c : chosen) if (!out.contains(c)) out.add(c);
        if (out.isEmpty()) out.add(def != null ? def : new Cal(PRIMARY, "", "", true));
        return out;
    }

    /**
     * Order the queue items are written in: primary first (it keeps the recording's own id, so a fallback to primary
     * from another calendar is the same event id → Google answers 409 and no duplicate appears), the rest as spoken.
     * The first item also carries the invitees.
     */
    public static List<Cal> writeOrder(List<Cal> targets) {
        List<Cal> out = new ArrayList<>();
        for (Cal c : targets) if (c.primary) out.add(c);
        for (Cal c : targets) if (!c.primary) out.add(c);
        return out;
    }

    public static List<String> ids(List<Cal> cals) {
        List<String> ids = new ArrayList<>();
        for (Cal c : cals) ids.add(c.id);
        return ids;
    }

    public static List<String> labels(List<Cal> cals) {
        List<String> l = new ArrayList<>();
        for (Cal c : cals) l.add(c.label());
        return l;
    }

    /** «ביומן: עבודה» / «ביומנים: עבודה · משפחה». */
    public static String chipText(List<Cal> targets) {
        StringBuilder b = new StringBuilder(targets.size() > 1 ? "ביומנים: " : "ביומן: ");
        for (int i = 0; i < targets.size(); i++) { if (i > 0) b.append(" · "); b.append(targets.get(i).label()); }
        return b.toString();
    }

    /** Chip while a name fitted several calendars. */
    public static final String CHIP_PICK = "בחרו יומן ▾";

    // ---------------------------------------------------------------- queue / write

    /**
     * Queue id for the n-th calendar of one recording. The first keeps the recording id unchanged (so a single
     * calendar is byte-for-byte the old item); later ones get their own stable id → their own idempotent event id.
     */
    public static String childId(String baseId, int index) {
        if (baseId == null || index <= 0) return baseId;
        return baseId + "-c" + index;
    }

    /** Calendars/{id}/events URL. «primary» yields exactly the URL used before. */
    public static String eventsUrl(String calendarId) {
        String id = calendarId == null || calendarId.isEmpty() ? PRIMARY : calendarId;
        String enc;
        try { enc = java.net.URLEncoder.encode(id, "UTF-8").replace("+", "%20"); } catch (Exception e) { enc = id; }
        return "https://www.googleapis.com/calendar/v3/calendars/" + enc + "/events";
    }

    /**
     * A write to a non-primary calendar that cannot work (calendar deleted, or no write permission) falls back to primary.
     * A missing OAuth scope (401, or 403 «insufficient…») is NOT a fallback case: it stays the existing re-consent path.
     */
    public static boolean shouldFallBack(String calendarId, int code, String body) {
        if (calendarId == null || calendarId.isEmpty() || PRIMARY.equals(calendarId)) return false;
        if (code == 404 || code == 410) return true;
        if (code != 403) return false;
        String b = body == null ? "" : body.replaceAll("\\s+", "").toLowerCase(java.util.Locale.ROOT);
        if (b.contains("insufficientpermissions") || b.contains("insufficientscope") || b.contains("scope_insufficient")) return false;
        if (b.contains("ratelimit") || b.contains("quota")) return false;
        return b.contains("\"reason\":\"forbidden\"") || b.contains("writeraccessrequired") || b.contains("requiredaccesslevel")
            || b.contains("notacalendaruser") || b.contains("forbiddenfornonorganizer") || b.contains("notfound");
    }

    public static String fallbackMessage(String calendarLabel) {
        String n = calendarLabel == null || calendarLabel.isEmpty() ? "שנבחר" : "«" + calendarLabel + "»";
        return "היומן " + n + " לא זמין או שאין הרשאת כתיבה – הפגישה נרשמה ביומן הראשי";
    }
    public static final String FALLBACK_TITLE = "הפגישה נרשמה ביומן הראשי";

    // ---------------------------------------------------------------- phone calendars in the same list

    /**
     * Phone calendars (Calendar Provider) live in the same «יומנים» list as Google calendars. Their id is
     * {@code device:<Calendar Provider _ID>} so the selection, default, short names and «ביומן X» routing above work unchanged.
     */
    public static final String DEVICE_PREFIX = "device:";

    public static boolean isDevice(String id) { return id != null && id.startsWith(DEVICE_PREFIX); }
    public static boolean isDevice(Cal c) { return c != null && isDevice(c.id); }

    public static String deviceCalId(long providerId) { return DEVICE_PREFIX + providerId; }

    /** Calendar Provider _ID of a {@code device:} id, or -1. */
    public static long deviceProviderId(String id) {
        if (!isDevice(id)) return -1L;
        try { long v = Long.parseLong(id.substring(DEVICE_PREFIX.length())); return v > 0 ? v : -1L; }
        catch (NumberFormatException e) { return -1L; }
    }

    /**
     * One meeting is never written to Google AND a phone calendar. When a phone calendar is among the targets, only the
     * first named calendar is kept (spoken order). Google-only targets keep today's behaviour (one item per Google calendar).
     */
    public static List<Cal> singleDestination(List<Cal> targets) {
        List<Cal> out = new ArrayList<>();
        if (targets == null || targets.isEmpty()) return out;
        boolean anyDevice = false;
        for (Cal c : targets) if (isDevice(c)) anyDevice = true;
        if (!anyDevice) { out.addAll(targets); return out; }
        out.add(targets.get(0));
        return out;
    }

    /** Result of checking phone targets before the card: the calendars to write, and the label that fell back (or null). */
    public static final class Resolved {
        public final List<Cal> targets;
        public final String fellBackFrom;
        Resolved(List<Cal> targets, String fellBackFrom) { this.targets = targets; this.fellBackFrom = fellBackFrom; }
    }

    /**
     * A phone calendar that is gone or not writable any more is replaced by Google primary (never lost, never written twice).
     * {@code writableDeviceIds} = the {@code device:} ids that can be written now.
     */
    public static Resolved resolveDevice(List<Cal> targets, Set<String> writableDeviceIds) {
        List<Cal> out = new ArrayList<>();
        String fell = null;
        Cal primary = new Cal(PRIMARY, "", "", true);
        for (Cal c : targets == null ? Collections.<Cal>emptyList() : targets) {
            if (isDevice(c) && (writableDeviceIds == null || !writableDeviceIds.contains(c.id))) {
                if (fell == null) fell = c.label();
                if (!out.contains(primary)) out.add(primary);
            } else if (!out.contains(c)) out.add(c);
        }
        return new Resolved(out, fell);
    }

    /** Short Hebrew notice when a phone calendar could not be used. */
    public static String deviceFallbackMessage(String calendarLabel) {
        String n = calendarLabel == null || calendarLabel.isEmpty() ? "שנבחר" : "«" + calendarLabel + "»";
        return "היומן " + n + " בטלפון לא זמין – הפגישה נרשמה ביומן Google";
    }

    /** Same notice on the card, before the meeting is saved. */
    public static String deviceFallbackCardMessage(String calendarLabel) {
        String n = calendarLabel == null || calendarLabel.isEmpty() ? "שנבחר" : "«" + calendarLabel + "»";
        return "היומן " + n + " בטלפון לא זמין – הפגישה תירשם ביומן Google";
    }

    /**
     * True for the queue errors after which a phone-calendar item is skipped and the meeting goes to Google primary: the calendar is gone,
     * the permission is gone, or «יומן המכשיר» was disconnected. Also for items of the old single-calendar days (no calendar id).
     */
    public static boolean deviceShouldFallBack(String calendarId, String error) {
        if (error == null) return false;
        return error.equals(DEVICE_ERR_GONE) || error.equals(DEVICE_ERR_PERMISSION) || error.equals(DEVICE_ERR_UNAVAILABLE);
    }
    // the same strings as DeviceCalendar.ERR_* (kept here so the decision is unit-tested without Android)
    public static final String DEVICE_ERR_PERMISSION = "אין גישה ליומן המכשיר. אשרו קריאה וכתיבה בהגדרות.";
    public static final String DEVICE_ERR_UNAVAILABLE = "יומן המכשיר מנותק או שאין יומן זמין בטלפון.";
    public static final String DEVICE_ERR_GONE = "היומן שנבחר לא זמין. בחרו יומן אחר ב״יומנים״.";

    // ---------------------------------------------------------------- «יומן המכשיר» connect / disconnect, Google sign-out, card headline

    public static boolean hasPrimary(List<Cal> cals) {
        if (cals != null) for (Cal c : cals) if (c.primary) return true;
        return false;
    }

    /**
     * The default shown when «יומנים» opens: the saved one if it is in the list, else Google «ראשי», else (a list of phone calendars only,
     * no Google account) the first phone calendar. So a phone-only list always has a real default.
     */
    public static String initialDefault(List<Cal> fresh, String savedDefault) {
        if (fresh != null) for (Cal c : fresh) if (c.id.equals(savedDefault)) return savedDefault;
        if (hasPrimary(fresh)) return PRIMARY;
        return fresh != null && !fresh.isEmpty() ? fresh.get(0).id : PRIMARY;
    }

    /** Toast after «נתק» on «יומן המכשיר». */
    public static String disconnectNotice(boolean hadPhoneDefault) {
        return hadPhoneDefault
            ? "יומן המכשיר נותק. ברירת המחדל חזרה ליומן הראשי ב-Google."
            : "יומן המכשיר נותק. יומני הטלפון יצאו מהרשימה.";
    }

    /** What stays of the choices in «יומנים» when the Google account signs out: the phone-calendar picks only (Google calendars belong to the account). */
    public static final class Kept {
        public final Set<String> checked;
        public final String defaultId;
        public final Map<String, String> aliases;
        /** False = nothing left to keep: the caller clears every choice (back to the old behaviour). */
        public final boolean any;
        Kept(Set<String> checked, String defaultId, Map<String, String> aliases, boolean any) {
            this.checked = checked; this.defaultId = defaultId; this.aliases = aliases; this.any = any;
        }
    }

    public static Kept keepPhoneOnly(Set<String> checked, String defaultId, Map<String, String> aliases) {
        Set<String> c = new LinkedHashSet<>();
        if (checked != null) for (String id : checked) if (isDevice(id)) c.add(id);
        Map<String, String> a = new LinkedHashMap<>();
        if (aliases != null) for (Map.Entry<String, String> e : aliases.entrySet()) if (isDevice(e.getKey())) a.put(e.getKey(), e.getValue());
        String d = isDevice(defaultId) ? defaultId : PRIMARY;
        if (isDevice(d)) c.add(d);
        return new Kept(c, d, a, !c.isEmpty());
    }

    /** Adds a phone calendar to the cached phone list when it is not there yet (the list is otherwise refreshed only when «יומנים» opens). */
    public static List<Cal> addDevice(List<Cal> cached, Cal cal) {
        List<Cal> out = new ArrayList<>(cached == null ? Collections.<Cal>emptyList() : cached);
        if (cal != null && !out.contains(cal)) out.add(cal);
        return out;
    }

    /**
     * Card headline: ALWAYS the calendar the meeting goes to. Primary Google stays «יומן גוגל» (as always); any other calendar, Google or phone,
     * is named; several calendars (several Google ones named in one sentence) are listed.
     */
    public static String headline(List<Cal> targets) {
        if (targets == null || targets.isEmpty()) return CalQueueLogic.cardHeadline(false);
        if (targets.size() == 1) {
            Cal c = targets.get(0);
            return c.primary ? CalQueueLogic.cardHeadline(false) : CalQueueLogic.cardHeadlineNamed(c.label());
        }
        StringBuilder b = new StringBuilder("פגישה · יירשם ביומנים: ");
        for (int i = 0; i < targets.size(); i++) { if (i > 0) b.append(" · "); b.append(targets.get(i).label()); }
        return b.toString();
    }

    /** Hidden explanation behind the «ⓘ» next to «יומנים» in Settings. */
    public static final String INFO_TEXT =
        "כל פגישה נרשמת ביומן אחד: ביומן שאמרת בהקלטה (\"ביומן משפחה\"), ואם לא אמרת, בברירת המחדל. "
        + "לחיצה ארוכה על יומן נותנת לו שם לדיבור. יומן בטלפון של אותו חשבון Google לא נרשם פעמיים.";

    /** Grey tag on a phone calendar that is the same Google account. Maqaf (U+05BE) keeps «ב־Google» in RTL order. */
    public static final String SAME_AS_GOOGLE_TAG = "כבר ב\u05BEGoogle";

    // ---------------------------------------------------------------- aliases (id → short name) helpers

    public static Map<String, String> parseAliases(String json) {
        Map<String, String> m = new LinkedHashMap<>();
        if (json == null || json.isEmpty()) return m;
        try {
            JSONObject o = new JSONObject(json);
            java.util.Iterator<String> it = o.keys();
            while (it.hasNext()) { String k = it.next(); String v = o.optString(k, "").trim(); if (!v.isEmpty()) m.put(k, v); }
        } catch (Exception ignored) { m.clear(); }
        return m;
    }

    public static String aliasesJson(Map<String, String> m) {
        JSONObject o = new JSONObject();
        try { for (Map.Entry<String, String> e : m.entrySet()) if (!e.getValue().trim().isEmpty()) o.put(e.getKey(), e.getValue().trim()); }
        catch (Exception ignored) { }
        return o.toString();
    }

    private GCalLogic() {}
}
