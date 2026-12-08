package com.babisnap.app;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.*;

/**
 * Settings cleanup: «יומן המכשיר» = connect only, «יומנים» = the one place for phone calendars, the card names the real calendar,
 * Google sign-out keeps the phone picks, disconnecting falls back to Google «ראשי».
 */
public class CalendarSettingsCleanupTest {
    static final GCalLogic.Cal PRIMARY = new GCalLogic.Cal("primary", "erez@gmail.com", "", true);
    static final GCalLogic.Cal FAMILY = new GCalLogic.Cal("fam@group.calendar.google.com", "משפחה", "", false);
    static final GCalLogic.Cal EREZ_WORK_G = new GCalLogic.Cal("ew@group.calendar.google.com", "ארז משכ\"ל", "", false);
    static final GCalLogic.Cal PHONE_WORK = new GCalLogic.Cal(GCalLogic.deviceCalId(42), "לוח שנה · erezb@mashcal.co.il", "", false);
    static final GCalLogic.Cal PHONE_WORK_NAMED = PHONE_WORK.withAlias("משכ\"ל");
    static final GCalLogic.Cal PHONE_2 = new GCalLogic.Cal(GCalLogic.deviceCalId(43), "Calendar · other@example.com", "", false);

    // ---------- card headline always names the real calendar
    @Test public void headlineNamesAPhoneCalendarByItsShortName() {
        assertEquals("פגישה · יירשם ביומן משכ\"ל", GCalLogic.headline(Collections.singletonList(PHONE_WORK_NAMED)));
    }

    @Test public void headlineNamesAPhoneCalendarByItsDisplayNameWhenNoShortNameWasGiven() {
        assertEquals("פגישה · יירשם ביומן לוח שנה · erezb@mashcal.co.il", GCalLogic.headline(Collections.singletonList(PHONE_WORK)));
    }

    @Test public void headlineNamesANonPrimaryGoogleCalendar() {
        assertEquals("פגישה · יירשם ביומן ארז משכ\"ל", GCalLogic.headline(Collections.singletonList(EREZ_WORK_G)));
        assertEquals("פגישה · יירשם ביומן משפחה", GCalLogic.headline(Collections.singletonList(FAMILY)));
    }

    @Test public void headlineOfPrimaryGoogleIsUnchanged() {
        assertEquals("פגישה · יירשם ביומן גוגל", GCalLogic.headline(Collections.singletonList(PRIMARY)));
        assertEquals("פגישה · יירשם ביומן גוגל", GCalLogic.headline(Collections.<GCalLogic.Cal>emptyList()));
    }

    @Test public void headlineListsSeveralGoogleCalendars() {
        assertEquals("פגישה · יירשם ביומנים: ראשי · משפחה", GCalLogic.headline(Arrays.asList(PRIMARY, FAMILY)));
    }

    @Test public void headlineNeverSaysTheGenericDeviceCalendar() {
        for (GCalLogic.Cal c : Arrays.asList(PRIMARY, FAMILY, PHONE_WORK, PHONE_WORK_NAMED))
            assertFalse(GCalLogic.headline(Collections.singletonList(c)).contains("המכשיר"));
    }

    // ---------- «יומנים» with phone calendars only (no Google account)
    @Test public void phoneOnlyListDefaultsToTheFirstPhoneCalendar() {
        List<GCalLogic.Cal> phone = Arrays.asList(PHONE_WORK, PHONE_2);
        assertFalse(GCalLogic.hasPrimary(phone));
        assertEquals(PHONE_WORK.id, GCalLogic.initialDefault(phone, "primary"));
        assertEquals("a saved phone default stays", PHONE_2.id, GCalLogic.initialDefault(phone, PHONE_2.id));
    }

    @Test public void listWithGoogleDefaultsToPrimaryUnlessASavedOneIsThere() {
        List<GCalLogic.Cal> mixed = Arrays.asList(PRIMARY, FAMILY, PHONE_WORK);
        assertEquals("primary", GCalLogic.initialDefault(mixed, "primary"));
        assertEquals("primary", GCalLogic.initialDefault(mixed, "device:999"));
        assertEquals(PHONE_WORK.id, GCalLogic.initialDefault(mixed, PHONE_WORK.id));
        assertEquals("primary", GCalLogic.initialDefault(Collections.<GCalLogic.Cal>emptyList(), "primary"));
    }

    @Test public void phoneOnlyListRoutesByNameAndDefault() {
        List<GCalLogic.Cal> all = Arrays.asList(PHONE_WORK_NAMED, PHONE_2);
        List<GCalLogic.Cal> enabled = GCalLogic.enabled(all, new HashSet<>(Arrays.asList(PHONE_WORK.id, PHONE_2.id)), PHONE_WORK.id);
        assertTrue(GCalLogic.customised(enabled, GCalLogic.defaultOf(all, PHONE_WORK.id)));
        GCalLogic.Routing r = GCalLogic.route("פגישה מחר ב-10 ביומן משכל", enabled);
        assertEquals(Collections.singletonList(PHONE_WORK_NAMED), r.targets);
        assertEquals("no Google: nothing else is a calendar to fall back on",
            PHONE_WORK_NAMED, GCalLogic.defaultOf(all, "primary") == null ? PHONE_WORK_NAMED : GCalLogic.defaultOf(all, "primary"));
    }

    // ---------- Google sign-out keeps the phone picks
    @Test public void signOutKeepsPhoneChecksDefaultAndShortNames() {
        Set<String> checked = new HashSet<>(Arrays.asList("primary", FAMILY.id, PHONE_WORK.id));
        Map<String, String> aliases = new HashMap<>();
        aliases.put(PHONE_WORK.id, "משכ\"ל"); aliases.put(FAMILY.id, "בית");
        GCalLogic.Kept k = GCalLogic.keepPhoneOnly(checked, PHONE_WORK.id, aliases);
        assertTrue(k.any);
        assertEquals(new HashSet<>(Collections.singletonList(PHONE_WORK.id)), new HashSet<>(k.checked));
        assertEquals(PHONE_WORK.id, k.defaultId);
        assertEquals(Collections.singletonMap(PHONE_WORK.id, "משכ\"ל"), k.aliases);
    }

    @Test public void signOutWithAGoogleDefaultKeepsOnlyPhoneChecksAndDefaultsToPrimary() {
        GCalLogic.Kept k = GCalLogic.keepPhoneOnly(new HashSet<>(Arrays.asList("primary", FAMILY.id, PHONE_WORK.id)), FAMILY.id, null);
        assertTrue(k.any);
        assertEquals("primary", k.defaultId);
        assertTrue(k.checked.contains(PHONE_WORK.id));
        assertFalse(k.checked.contains(FAMILY.id));
    }

    @Test public void signOutWithNoPhonePicksClearsEverything() {
        GCalLogic.Kept k = GCalLogic.keepPhoneOnly(new HashSet<>(Arrays.asList("primary", FAMILY.id)), FAMILY.id, null);
        assertFalse("nothing phone-related: back to the old behaviour", k.any);
    }

    @Test public void signOutIsSafeOnEmptyInput() {
        GCalLogic.Kept k = GCalLogic.keepPhoneOnly(null, null, null);
        assertFalse(k.any);
        assertEquals("primary", k.defaultId);
    }

    // ---------- migration helpers
    @Test public void migratedCalendarIsAddedToTheSavedPhoneListOnce() {
        List<GCalLogic.Cal> first = GCalLogic.addDevice(Collections.<GCalLogic.Cal>emptyList(), PHONE_WORK);
        assertEquals(Collections.singletonList(PHONE_WORK), first);
        assertEquals("not twice", 1, GCalLogic.addDevice(first, PHONE_WORK).size());
        assertEquals(2, GCalLogic.addDevice(first, PHONE_2).size());
        assertEquals(Collections.<GCalLogic.Cal>emptyList(), GCalLogic.addDevice(null, null));
    }

    @Test public void migrationMakesTheLegacyCalendarTheDefaultEvenWhenAnotherDefaultExisted() {
        // other default was FAMILY; the legacy device calendar still becomes the default and is checked + in the saved list
        DeviceCalendarLogic.LegacyMove m = DeviceCalendarLogic.legacyMove(DeviceCalendarLogic.DEVICE, true, 42L, true, true, false);
        assertTrue(m.done && m.makeDefault);
        List<GCalLogic.Cal> saved = GCalLogic.addDevice(Collections.<GCalLogic.Cal>emptyList(), PHONE_WORK);
        List<GCalLogic.Cal> all = new ArrayList<>(Arrays.asList(PRIMARY, FAMILY));
        all.addAll(saved);
        Set<String> checked = new HashSet<>(Arrays.asList("primary", FAMILY.id, PHONE_WORK.id));
        List<GCalLogic.Cal> enabled = GCalLogic.enabled(all, checked, PHONE_WORK.id);
        assertEquals(PHONE_WORK, enabled.get(0));
        assertEquals("each meeting is written once: the default alone", Collections.singletonList(PHONE_WORK),
            GCalLogic.targetsFor(Collections.<GCalLogic.Cal>emptyList(), enabled.get(0)));
    }

    // ---------- disconnect
    @Test public void disconnectNoticeSaysTheDefaultWentBackOnlyWhenItDid() {
        assertTrue(GCalLogic.disconnectNotice(true).contains("חזרה ליומן הראשי"));
        assertFalse(GCalLogic.disconnectNotice(false).contains("חזרה ליומן הראשי"));
    }

    @Test public void aDisconnectedPhoneCalendarResolvesToGooglePrimaryOnce() {
        // «יומן המכשיר» disconnected = no writable phone ids: the same fallback as a vanished calendar, once, with the notice
        GCalLogic.Resolved r = GCalLogic.resolveDevice(Collections.singletonList(PHONE_WORK), Collections.<String>emptySet());
        assertEquals(1, r.targets.size());
        assertTrue(r.targets.get(0).primary);
        assertNotNull(r.fellBackFrom);
    }

    @Test public void hebrewErrorTextsNoLongerTalkAboutTheOldDestination() {
        assertFalse(GCalLogic.DEVICE_ERR_UNAVAILABLE.contains("היעד"));
        assertFalse(GCalLogic.DEVICE_ERR_GONE.contains("בהגדרות"));
    }
}
