package com.babisnap.app;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.*;

/** One «יומנים» list for Google and phone calendars: dedup by email, geresh-free names, one destination, default, fallback. */
public class UnifiedCalendarsTest {
    static final GCalLogic.Cal PRIMARY = new GCalLogic.Cal("primary", "erez@gmail.com", "", true);
    static final GCalLogic.Cal FAMILY = new GCalLogic.Cal("fam@group.calendar.google.com", "משפחה", "", false);
    static final GCalLogic.Cal EREZ_WORK_G = new GCalLogic.Cal("ew@group.calendar.google.com", "ארז משכ\"ל", "", false);
    static final GCalLogic.Cal PHONE_WORK = new GCalLogic.Cal(GCalLogic.deviceCalId(42), "Calendar · erezb@mashcal.co.il", "משכ\"ל", false);

    static List<GCalLogic.Cal> all() { return Arrays.asList(PRIMARY, FAMILY, EREZ_WORK_G, PHONE_WORK); }
    static List<GCalLogic.Cal> enabled(String def) {
        return GCalLogic.enabled(all(), new HashSet<>(Arrays.asList("primary", FAMILY.id, EREZ_WORK_G.id, PHONE_WORK.id)), def);
    }

    // ---------- dedup by email
    @Test public void phoneCalendarOfTheSameGoogleAccountIsTheSameDestination() {
        assertTrue(DeviceCalendarLogic.sameGoogleAccount("erezbabayan@gmail.com", "erezbabayan@gmail.com", ""));
        assertTrue(DeviceCalendarLogic.sameGoogleAccount("ErezBabayan@Gmail.com", " erezbabayan@gmail.com ", null));
        assertTrue("owner account counts too", DeviceCalendarLogic.sameGoogleAccount("erezbabayan@gmail.com", "Calendar", "erezbabayan@gmail.com"));
    }

    @Test public void otherAccountsAreSeparateDestinations() {
        assertFalse(DeviceCalendarLogic.sameGoogleAccount("erezbabayan@gmail.com", "erezb@mashcal.co.il", "erezb@mashcal.co.il"));
        assertFalse(DeviceCalendarLogic.sameGoogleAccount("erezbabayan@gmail.com", "Calendar", ""));
        assertFalse("no Google account → nothing is a duplicate", DeviceCalendarLogic.sameGoogleAccount(null, "erezbabayan@gmail.com", ""));
        assertFalse(DeviceCalendarLogic.sameGoogleAccount("not an email", "not an email", ""));
    }

    // ---------- names
    @Test public void gereshAndGershayimDoNotMatter() {
        String n = GCalLogic.normalize("משכ\"ל");
        assertEquals("משכל", n);
        assertEquals(n, GCalLogic.normalize("משכ״ל"));
        assertEquals(n, GCalLogic.normalize("משכל"));
        assertEquals(n, GCalLogic.normalize("משכ'ל"));
        assertEquals("edge punctuation still becomes space", "ימי הולדת", GCalLogic.normalize("ימי-הולדת"));
    }

    @Test public void spokenNameWithoutGereshRoutesToThePhoneCalendar() {
        GCalLogic.Routing r = GCalLogic.route("פגישה מחר ב-10 ביומן משכל", enabled("primary"));
        assertEquals(Collections.singletonList(PHONE_WORK), r.targets);
        assertEquals("פגישה מחר ב-10 ביומן", r.text);
        assertEquals(Collections.singletonList(PHONE_WORK), GCalLogic.route("ביומן משכ\"ל פגישה מחר", enabled("primary")).targets);
    }

    @Test public void bareNameWithoutBeyomanDoesNotRoute() {
        GCalLogic.Routing r = GCalLogic.route("פגישה מחר ב-10 משכ\"ל", enabled("primary"));
        assertFalse(r.matched);
        assertEquals(PRIMARY, GCalLogic.targetsFor(r.targets, GCalLogic.defaultOf(all(), "primary")).get(0));
    }

    @Test public void googleCalendarNameStillGoesToGoogle() {
        assertEquals(Collections.singletonList(FAMILY), GCalLogic.route("ביומן משפחה ארוחה מחר", enabled("primary")).targets);
    }

    @Test public void nameOfTwoCalendarsStaysAmbiguousSoTheCardAsks() {
        GCalLogic.Cal gAlias = EREZ_WORK_G.withAlias("משכל");
        List<GCalLogic.Cal> cals = Arrays.asList(PRIMARY, gAlias, PHONE_WORK);
        GCalLogic.Routing r = GCalLogic.route("ביומן משכ\"ל פגישה מחר", cals);
        assertTrue(r.targets.isEmpty());
        assertEquals(1, r.ambiguous.size());
        assertEquals(2, r.ambiguous.get(0).size());
    }

    // ---------- one destination, default
    @Test public void aPhoneCalendarIsNeverWrittenTogetherWithGoogle() {
        assertEquals(Collections.singletonList(PHONE_WORK), GCalLogic.singleDestination(Arrays.asList(PHONE_WORK, FAMILY)));
        assertEquals(Collections.singletonList(FAMILY), GCalLogic.singleDestination(Arrays.asList(FAMILY, PHONE_WORK)));
        assertEquals("Google-only keeps today's behaviour", Arrays.asList(FAMILY, PRIMARY),
            GCalLogic.singleDestination(Arrays.asList(FAMILY, PRIMARY)));
        assertTrue(GCalLogic.singleDestination(null).isEmpty());
    }

    @Test public void noNameGoesToTheSingleDefaultWhichMayBeAPhoneCalendar() {
        GCalLogic.Cal def = GCalLogic.defaultOf(all(), PHONE_WORK.id);
        assertEquals(PHONE_WORK, def);
        assertEquals(Collections.singletonList(PHONE_WORK), GCalLogic.targetsFor(Collections.<GCalLogic.Cal>emptyList(), def));
        assertEquals("ראשי unless the user picks", PRIMARY, GCalLogic.defaultOf(all(), GCalLogic.PRIMARY));
    }

    @Test public void untouchedUserIsNotCustomised() {
        List<GCalLogic.Cal> en = GCalLogic.enabled(all(), new HashSet<>(Collections.singleton("primary")), "primary");
        assertFalse(GCalLogic.customised(en, PRIMARY));
    }

    // ---------- device ids
    @Test public void deviceIdsRoundTrip() {
        assertTrue(GCalLogic.isDevice(PHONE_WORK));
        assertFalse(GCalLogic.isDevice(FAMILY));
        assertFalse(GCalLogic.isDevice((String) null));
        assertEquals(42L, GCalLogic.deviceProviderId(PHONE_WORK.id));
        assertEquals(-1L, GCalLogic.deviceProviderId("device:x"));
        assertEquals(-1L, GCalLogic.deviceProviderId("device:0"));
        assertEquals(-1L, GCalLogic.deviceProviderId("primary"));
        List<GCalLogic.Cal> back = GCalLogic.fromCache(GCalLogic.toCache(Collections.singletonList(PHONE_WORK)));
        assertEquals(PHONE_WORK.id, back.get(0).id);
    }

    // ---------- fallback
    @Test public void missingPhoneCalendarFallsBackToGooglePrimaryOnce() {
        GCalLogic.Resolved r = GCalLogic.resolveDevice(Collections.singletonList(PHONE_WORK), Collections.<String>emptySet());
        assertEquals(1, r.targets.size());
        assertTrue(r.targets.get(0).primary);
        assertEquals("משכ\"ל", r.fellBackFrom);
        GCalLogic.Resolved ok = GCalLogic.resolveDevice(Collections.singletonList(PHONE_WORK), Collections.singleton(PHONE_WORK.id));
        assertEquals(Collections.singletonList(PHONE_WORK), ok.targets);
        assertNull(ok.fellBackFrom);
        GCalLogic.Resolved g = GCalLogic.resolveDevice(Collections.singletonList(FAMILY), null);
        assertEquals("Google targets are not touched", Collections.singletonList(FAMILY), g.targets);
    }

    @Test public void queueFallsBackForAPhoneCalendarThatIsGoneBlockedOrDisconnected() {
        assertTrue(GCalLogic.deviceShouldFallBack(PHONE_WORK.id, DeviceCalendar.ERR_GONE));
        assertTrue(GCalLogic.deviceShouldFallBack(PHONE_WORK.id, DeviceCalendar.ERR_PERMISSION));
        assertTrue("«יומן המכשיר» disconnected", GCalLogic.deviceShouldFallBack(PHONE_WORK.id, DeviceCalendar.ERR_UNAVAILABLE));
        assertFalse("a provider failure is not a fallback", GCalLogic.deviceShouldFallBack(PHONE_WORK.id, DeviceCalendar.ERR_FAILED));
        assertFalse(GCalLogic.deviceShouldFallBack(PHONE_WORK.id, null));
        assertTrue("items of the old single-calendar days (no calendar id) now go to Google instead of failing",
            GCalLogic.deviceShouldFallBack("", DeviceCalendar.ERR_UNAVAILABLE));
        assertTrue(GCalLogic.deviceShouldFallBack("", DeviceCalendar.ERR_GONE));
    }

    @Test public void hebrewTexts() {
        assertEquals("היומן «משכ\"ל» בטלפון לא זמין – הפגישה נרשמה ביומן Google", GCalLogic.deviceFallbackMessage("משכ\"ל"));
        assertEquals("היומן «משכ\"ל» בטלפון לא זמין – הפגישה תירשם ביומן Google", GCalLogic.deviceFallbackCardMessage("משכ\"ל"));
        assertEquals("פגישה · יירשם ביומן משכ\"ל", CalQueueLogic.cardHeadlineNamed("משכ\"ל"));
        assertEquals("פגישה · יירשם ביומן גוגל", CalQueueLogic.cardHeadline(false));
        assertTrue("maqaf, not a hyphen, so RTL keeps «ב־Google»", GCalLogic.SAME_AS_GOOGLE_TAG.contains("ב\u05BEGoogle"));
        assertFalse(GCalLogic.SAME_AS_GOOGLE_TAG.contains("-"));
        assertTrue(GCalLogic.INFO_TEXT.startsWith("כל פגישה נרשמת ביומן אחד"));
    }
}
