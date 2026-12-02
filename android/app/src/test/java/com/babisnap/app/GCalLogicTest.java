package com.babisnap.app;

import static org.junit.Assert.*;

import org.json.JSONObject;
import org.junit.Test;

import java.util.*;

/** Several Google calendars: list parsing, selection, routing words (incl. the ב prefix), ambiguity, fallback, multi-write ids, rollback. */
public class GCalLogicTest {
    static final GCalLogic.Cal PRIMARY = new GCalLogic.Cal("primary", "erez@gmail.com", "", true);
    static final GCalLogic.Cal FAMILY = new GCalLogic.Cal("fam@group.calendar.google.com", "משפחה", "", false);
    static final GCalLogic.Cal WORK = new GCalLogic.Cal("work@group.calendar.google.com", "עבודה", "", false);
    static final GCalLogic.Cal BDAY = new GCalLogic.Cal("bd@group.calendar.google.com", "ימי הולדת", "", false);
    static List<GCalLogic.Cal> all() { return Arrays.asList(PRIMARY, FAMILY, WORK, BDAY); }

    // ---------- list
    @Test public void listKeepsOnlyOwnerAndWriterAndPutsPrimaryFirst() {
        String json = "{\"items\":["
            + "{\"id\":\"fam@x\",\"summary\":\"משפחה\",\"accessRole\":\"writer\"},"
            + "{\"id\":\"ro@x\",\"summary\":\"קריאה בלבד\",\"accessRole\":\"reader\"},"
            + "{\"id\":\"fb@x\",\"summary\":\"פנוי/עסוק\",\"accessRole\":\"freeBusyReader\"},"
            + "{\"id\":\"erez@gmail.com\",\"summary\":\"erez@gmail.com\",\"accessRole\":\"owner\",\"primary\":true},"
            + "{\"id\":\"gone@x\",\"summary\":\"נמחק\",\"accessRole\":\"owner\",\"deleted\":true},"
            + "{\"id\":\"w@x\",\"summary\":\"עבודה\",\"summaryOverride\":\"העבודה שלי\",\"accessRole\":\"owner\"}]}";
        List<GCalLogic.Cal> l = GCalLogic.parseList(json);
        assertEquals(3, l.size());
        assertEquals("primary", l.get(0).id);              // primary is always addressed as «primary»
        assertTrue(l.get(0).primary);
        assertEquals("fam@x", l.get(1).id);
        assertEquals("העבודה שלי", l.get(2).name);           // user's own name for it wins
    }

    @Test public void brokenListIsEmptyNotACrash() {
        assertTrue(GCalLogic.parseList("not json").isEmpty());
        assertTrue(GCalLogic.parseList("{}").isEmpty());
    }

    @Test public void cacheRoundTrip() {
        List<GCalLogic.Cal> back = GCalLogic.fromCache(GCalLogic.toCache(all()));
        assertEquals(4, back.size());
        assertEquals("ימי הולדת", back.get(3).name);
        assertTrue(back.get(0).primary);
        assertTrue(GCalLogic.fromCache("garbage").isEmpty());
    }

    // ---------- selection
    @Test public void defaultSelectionIsPrimaryOnlyAndNotCustomised() {
        Set<String> checked = new HashSet<>(Collections.singleton("primary"));
        List<GCalLogic.Cal> en = GCalLogic.enabled(all(), checked, "primary");
        assertEquals(1, en.size());
        assertFalse("nothing chosen = exactly today's behaviour", GCalLogic.customised(en, GCalLogic.defaultOf(all(), "primary")));
        assertEquals("ראשי", GCalLogic.rowSummary(en, PRIMARY));
    }

    @Test public void defaultIsAlwaysEnabledAndFirst() {
        List<GCalLogic.Cal> en = GCalLogic.enabled(all(), new HashSet<>(Collections.singleton("primary")), WORK.id);
        assertEquals(WORK, en.get(0));
        assertEquals(2, en.size());
        assertTrue(GCalLogic.customised(en, WORK));
        assertEquals("עבודה +1", GCalLogic.rowSummary(en, WORK));
    }

    @Test public void deletedDefaultFallsBackToPrimary() {
        List<GCalLogic.Cal> now = Arrays.asList(PRIMARY, FAMILY);
        assertEquals(PRIMARY, GCalLogic.defaultOf(now, WORK.id));
        List<GCalLogic.Cal> en = GCalLogic.enabled(now, new HashSet<>(Arrays.asList("primary", WORK.id)), WORK.id);
        assertEquals(1, en.size());
        assertEquals(PRIMARY, en.get(0));
    }

    @Test public void emptyListMeansNothingUsable() {
        assertTrue(GCalLogic.enabled(Collections.<GCalLogic.Cal>emptyList(), new HashSet<String>(), "primary").isEmpty());
        assertNull(GCalLogic.defaultOf(Collections.<GCalLogic.Cal>emptyList(), "primary"));
    }

    @Test public void uncheckingTheDefaultReturnsToPrimary() {
        assertEquals("primary", GCalLogic.defaultAfterUncheck(WORK.id, WORK.id, "primary"));
        assertEquals(WORK.id, GCalLogic.defaultAfterUncheck(FAMILY.id, WORK.id, "primary"));
    }

    // ---------- routing words
    static GCalLogic.Routing route(String t) { return GCalLogic.route(t, GCalLogic.enabled(all(), new HashSet<>(Arrays.asList("primary", FAMILY.id, WORK.id, BDAY.id)), "primary")); }

    @Test public void workCalendarWithBetPrefix() {
        GCalLogic.Routing r = route("פגישה ביומן עבודה מחר בעשר");
        assertTrue(r.matched);
        assertEquals(Collections.singletonList(WORK), r.targets);
        assertEquals("פגישה ביומן מחר בעשר", r.text);   // name gone, «ביומן» kept for the classifier
        assertTrue(r.ambiguous.isEmpty());
    }

    @Test public void otherPrefixesAndPositions() {
        assertEquals(Collections.singletonList(FAMILY), route("ליומן משפחה ארוחה מחר ב-8").targets);
        assertEquals(Collections.singletonList(FAMILY), route("יומן משפחה ארוחה מחר ב-8").targets);
        assertEquals(Collections.singletonList(WORK), route("ביומן של עבודה פגישה מחר בעשר").targets);
        assertEquals(Collections.singletonList(WORK), route("ביומן העבודה פגישה מחר בעשר").targets);
        GCalLogic.Routing end = route("פגישה עם דני מחר בעשר ביומן עבודה");
        assertEquals(Collections.singletonList(WORK), end.targets);
        assertEquals("פגישה עם דני מחר בעשר ביומן", end.text);
    }

    @Test public void multiWordNameAndPrimaryWord() {
        GCalLogic.Routing r = route("ביומן ימי הולדת יום הולדת לנועה ביום שני");
        assertEquals(Collections.singletonList(BDAY), r.targets);
        assertEquals("ביומן יום הולדת לנועה ביום שני", r.text);
        assertEquals(Collections.singletonList(PRIMARY), route("פגישה ביומן ראשי מחר בעשר").targets);
    }

    @Test public void noCalendarNameMeansDefaultAndTextUntouched() {
        GCalLogic.Routing r = route("פגישה עם דני מחר בעשר");
        assertFalse(r.matched);
        assertEquals("פגישה עם דני מחר בעשר", r.text);
        assertEquals(Collections.singletonList(PRIMARY), GCalLogic.targetsFor(r.targets, PRIMARY));
        GCalLogic.Routing plain = route("פגישה ביומן מחר בעשר");
        assertFalse(plain.matched);
        assertEquals("פגישה ביומן מחר בעשר", plain.text);
    }

    @Test public void unknownNameFallsToDefaultWithoutFailure() {
        GCalLogic.Routing r = route("פגישה ביומן חברים מחר בעשר");
        assertFalse(r.matched);
        assertEquals("פגישה ביומן חברים מחר בעשר", r.text);
        assertEquals(Collections.singletonList(WORK), GCalLogic.targetsFor(r.targets, WORK));
    }

    @Test public void onlyEnabledCalendarsAreNamed() {
        List<GCalLogic.Cal> onlyWork = GCalLogic.enabled(all(), new HashSet<>(Collections.singleton(WORK.id)), WORK.id);
        assertTrue(GCalLogic.route("ביומן משפחה פגישה מחר בעשר", onlyWork).targets.isEmpty());
        assertEquals(Collections.singletonList(WORK), GCalLogic.route("ביומן עבודה פגישה מחר בעשר", onlyWork).targets);
    }

    @Test public void aliasWorksAndSoDoesTheGoogleName() {
        Map<String, String> al = new HashMap<>(); al.put(FAMILY.id, "בית");
        List<GCalLogic.Cal> cals = GCalLogic.withAliases(all(), al);
        assertEquals("בית", cals.get(1).label());
        assertEquals(Collections.singletonList(cals.get(1)), GCalLogic.route("ביומן בית ארוחה מחר ב-8", cals).targets);
        assertEquals(Collections.singletonList(cals.get(1)), GCalLogic.route("ביומן משפחה ארוחה מחר ב-8", cals).targets);
    }

    @Test public void twoCalendarsWithTheSameNameAreAmbiguous() {
        GCalLogic.Cal work2 = new GCalLogic.Cal("work2@x", "עבודה", "", false);
        List<GCalLogic.Cal> cals = Arrays.asList(PRIMARY, WORK, work2);
        GCalLogic.Routing r = GCalLogic.route("פגישה ביומן עבודה מחר בעשר", cals);
        assertTrue(r.matched);
        assertTrue(r.targets.isEmpty());
        assertEquals(1, r.ambiguous.size());
        assertEquals(Arrays.asList(WORK, work2), r.ambiguous.get(0));
        assertEquals("פגישה ביומן מחר בעשר", r.text);
        // unresolved → default
        assertEquals(Collections.singletonList(PRIMARY), GCalLogic.targetsFor(r.targets, PRIMARY));
    }

    @Test public void aliasEqualToAnotherCalendarsNameIsAmbiguous() {
        Map<String, String> al = new HashMap<>(); al.put(FAMILY.id, "עבודה");
        GCalLogic.Routing r = GCalLogic.route("ביומן עבודה פגישה מחר", GCalLogic.withAliases(Arrays.asList(PRIMARY, FAMILY, WORK), al));
        assertEquals(1, r.ambiguous.size());
    }

    @Test public void multipleCalendarsInOneSentence() {
        GCalLogic.Routing r = route("פגישה ביומן עבודה ומשפחה מחר בעשר");
        assertEquals(Arrays.asList(WORK, FAMILY), r.targets);
        assertEquals("פגישה ביומן מחר בעשר", r.text);
        assertEquals(Arrays.asList(WORK, FAMILY), route("פגישה ביומן עבודה ו משפחה מחר בעשר").targets);
        assertEquals(Arrays.asList(WORK, FAMILY), route("פגישה ביומן עבודה וביומן משפחה מחר בעשר").targets);
        assertEquals(Arrays.asList(WORK, FAMILY), route("פגישה ביומן עבודה וגם משפחה מחר בעשר").targets);
        assertEquals("duplicates collapse", Collections.singletonList(WORK), route("ביומן עבודה ועבודה פגישה מחר").targets);
    }

    @Test public void aWordThatIsNotACalendarIsNotSwallowedAfterTheName() {
        GCalLogic.Routing r = route("ביומן עבודה ודני יפגשו מחר בעשר");
        assertEquals(Collections.singletonList(WORK), r.targets);
        assertEquals("ביומן ודני יפגשו מחר בעשר", r.text);
    }

    @Test public void routingKeepsTitleAndTimeParsingIdentical() throws Exception {
        String with = route("פגישה עם דני ביומן עבודה מחר בעשר").text;
        String without = "פגישה עם דני ביומן מחר בעשר";
        assertEquals(without, with);
        Classifier.Result a = Classifier.classify(with, true), b = Classifier.classify(without, true);
        assertEquals(b.kind, a.kind);
        assertEquals(b.stripped, a.stripped);
        HebrewParser p = new HebrewParser(ParserTest.r("Code.gs"));
        assertEquals(p.parseJson(b.stripped, 2026, 10, 22, 4, 60), p.parseJson(a.stripped, 2026, 10, 22, 4, 60));
        assertEquals(Classifier.Kind.MEETING, a.kind);
        assertFalse(a.stripped.contains("עבודה"));
    }

    // ---------- chip text
    @Test public void chipShowsEveryCalendarName() {
        assertEquals("ביומן: ראשי", GCalLogic.chipText(Collections.singletonList(PRIMARY)));
        assertEquals("ביומנים: עבודה · משפחה", GCalLogic.chipText(Arrays.asList(WORK, FAMILY)));
    }

    // ---------- write path
    @Test public void primaryUrlIsExactlyTheOldUrl() {
        assertEquals("https://www.googleapis.com/calendar/v3/calendars/primary/events", GCalLogic.eventsUrl("primary"));
        assertEquals("https://www.googleapis.com/calendar/v3/calendars/primary/events", GCalLogic.eventsUrl(null));
        assertEquals("https://www.googleapis.com/calendar/v3/calendars/fam%40group.calendar.google.com/events", GCalLogic.eventsUrl(FAMILY.id));
        assertTrue(GCalLogic.eventsUrl("a#holiday@group.v.calendar.google.com").contains("a%23holiday%40group"));
    }

    @Test public void writeOrderPutsPrimaryFirst() {
        assertEquals(Arrays.asList(PRIMARY, WORK, FAMILY), GCalLogic.writeOrder(Arrays.asList(WORK, PRIMARY, FAMILY)));
    }

    @Test public void oneItemPerCalendarWithStableDistinctIdempotentIds() {
        String base = "bsnap-1b2c3d4e-0000-4000-8000-123456789abc";
        assertEquals("the first calendar keeps the recording id (single calendar = old item)", base, GCalLogic.childId(base, 0));
        String c1 = GCalLogic.childId(base, 1), c2 = GCalLogic.childId(base, 2);
        assertNotEquals(base, c1); assertNotEquals(c1, c2);
        assertEquals("a retry builds the same ids", c1, GCalLogic.childId(base, 1));
        String e0 = CalQueueLogic.googleEventId(base), e1 = CalQueueLogic.googleEventId(c1), e2 = CalQueueLogic.googleEventId(c2);
        assertNotNull(e1);
        assertEquals(3, new HashSet<>(Arrays.asList(e0, e1, e2)).size());
        assertEquals(e1, CalQueueLogic.googleEventId(GCalLogic.childId(base, 1))); // same event id on retry → Google 409 → no duplicate
        for (String id : Arrays.asList(e0, e1, e2)) assertTrue(id, id.matches("[a-v0-9]{5,1024}"));
    }

    @Test public void fallbackOnlyForNonPrimaryDeletedOrNoWriteAccess() {
        String forbidden = "{\"error\":{\"errors\":[{\"domain\":\"global\",\"reason\":\"forbidden\",\"message\":\"Forbidden\"}],\"code\":403}}";
        String scope = "{\"error\":{\"errors\":[{\"reason\":\"insufficientPermissions\",\"message\":\"Insufficient Permission\"}],\"code\":403}}";
        String rate = "{\"error\":{\"errors\":[{\"reason\":\"rateLimitExceeded\"}],\"code\":403}}";
        assertTrue(GCalLogic.shouldFallBack(WORK.id, 404, ""));
        assertTrue(GCalLogic.shouldFallBack(WORK.id, 410, ""));
        assertTrue(GCalLogic.shouldFallBack(WORK.id, 403, forbidden));
        assertFalse("missing OAuth scope = the old re-consent path", GCalLogic.shouldFallBack(WORK.id, 403, scope));
        assertFalse("rate limit is a retry", GCalLogic.shouldFallBack(WORK.id, 403, rate));
        assertFalse(GCalLogic.shouldFallBack(WORK.id, 401, ""));
        assertFalse(GCalLogic.shouldFallBack(WORK.id, 500, ""));
        assertFalse(GCalLogic.shouldFallBack(WORK.id, 200, ""));
        assertFalse("primary never falls back: unchanged behaviour", GCalLogic.shouldFallBack("primary", 404, ""));
        assertFalse(GCalLogic.shouldFallBack("primary", 403, forbidden));
        assertFalse(GCalLogic.shouldFallBack(null, 404, ""));
        assertTrue(GCalLogic.fallbackMessage("עבודה").contains("«עבודה»"));
        assertTrue(GCalLogic.fallbackMessage("עבודה").contains("יומן הראשי"));
    }

    @Test public void fallbackReusesTheRecordingIdSoPrimaryNeverGetsTwoCopies() {
        String base = "bsnap-1b2c3d4e-0000-4000-8000-123456789abc";
        // primary item (index 0) and a fallen-back item both insert with key = base → identical event id → Google answers 409
        assertEquals(CalQueueLogic.googleEventId(base), CalQueueLogic.googleEventId(base));
        assertEquals(CalQueueLogic.Outcome.DONE, CalQueueLogic.googleInsertOutcome(409));
    }

    // ---------- rollback
    @Test public void rollbackKeysCoverEveryStoredKey() throws Exception {
        List<String> declared = new ArrayList<>();
        for (java.lang.reflect.Field f : GCalStore.class.getDeclaredFields()) {
            if (f.getName().startsWith("P_")) { f.setAccessible(true); declared.add((String) f.get(null)); }
        }
        assertFalse(declared.isEmpty());
        assertTrue("resetToPrimary must delete every key the feature stores", Arrays.asList(GCalStore.ALL).containsAll(declared));
        assertEquals(declared.size(), GCalStore.ALL.length);
    }

    @Test public void afterRollbackStateEqualsFactoryState() {
        // factory state = no keys: nothing cached, nothing chosen → default calendar is primary only and not customised
        List<GCalLogic.Cal> none = GCalLogic.fromCache(null);
        assertTrue(none.isEmpty());
        assertFalse(GCalLogic.customised(GCalLogic.enabled(none, new HashSet<String>(), "primary"), GCalLogic.defaultOf(none, "primary")));
    }

    @Test public void queueItemsWithoutACalendarAreStillPrimary() throws Exception {
        // an item queued by an older version has no calendarId: the worker reads it as «primary»
        JSONObject old = new JSONObject().put("id", "x").put("route", "google");
        assertEquals("primary", old.optString("calendarId", GCalLogic.PRIMARY));
    }

    @Test public void featureSwitchIsOnAndScopeIsReadOnly() {
        assertTrue(GCalLogic.FEATURE_AVAILABLE);
        assertEquals("https://www.googleapis.com/auth/calendar.calendarlist.readonly", GCalLogic.SCOPE_LIST);
    }

    @Test public void aliasJsonRoundTrip() {
        Map<String, String> m = new LinkedHashMap<>(); m.put("a@x", "בית"); m.put("b@x", "  ");
        Map<String, String> back = GCalLogic.parseAliases(GCalLogic.aliasesJson(m));
        assertEquals(1, back.size());
        assertEquals("בית", back.get("a@x"));
    }
}
