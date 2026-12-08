package com.babisnap.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Saved choices for «יומנים» (several Google calendars). Nothing here is ever written until the user opens the
 * calendar list and changes something, so a user who touches nothing has none of these keys and behaves as before.
 * {@link #resetToPrimary} deletes every key = «חזרה ליומן הראשי» = exactly the old behaviour (always primary, no list call).
 */
final class GCalStore {
    static final String P_ON = "gcal_on";            // user changed something in the list
    static final String P_LIST = "gcal_list";        // cached writable calendars (JSON), refreshed only when the list is opened
    static final String P_CHECKED = "gcal_checked";  // ids available for recordings (JSON array)
    static final String P_DEFAULT = "gcal_default";  // id of the default calendar
    static final String P_ALIAS = "gcal_alias";      // id → short name (JSON object)
    static final String P_DEVICE = "gcal_device_list"; // cached phone calendars (ids «device:N»), refreshed only when the list is opened
    static final String[] ALL = {P_ON, P_LIST, P_CHECKED, P_DEFAULT, P_ALIAS, P_DEVICE};

    /**
     * True only when the user chose something beyond primary AND a calendar list is cached. Never makes a network call.
     * Works without a Google account when «יומן המכשיר» is connected (a list of phone calendars only).
     */
    static boolean active(Context c) {
        if (!GCalLogic.FEATURE_AVAILABLE) return false;
        SharedPreferences p = Core.prefs(c);
        if (!p.getBoolean(P_ON, false)) return false;
        if (p.getString("email", null) == null && !DeviceCalendar.connected(c)) return false;
        return GCalLogic.customised(enabled(c), defaultCal(c));
    }

    /** Google calendars first (as cached), then the phone calendars the user can pick (only while «יומן המכשיר» is connected; same-Google-account ones excluded). */
    static List<GCalLogic.Cal> all(Context c) {
        SharedPreferences p = Core.prefs(c);
        List<GCalLogic.Cal> list = new java.util.ArrayList<>(GCalLogic.fromCache(p.getString(P_LIST, null)));
        if (DeviceCalendar.connected(c)) list.addAll(GCalLogic.fromCache(p.getString(P_DEVICE, null)));
        return GCalLogic.withAliases(list, GCalLogic.parseAliases(p.getString(P_ALIAS, null)));
    }

    static void saveDeviceList(Context c, List<GCalLogic.Cal> cals) {
        Core.prefs(c).edit().putString(P_DEVICE, GCalLogic.toCache(cals)).apply();
    }

    /** Phone calendars split into pickable ones and ones that are the same Google account (shown grey, never written). */
    static final class PhoneCals {
        final List<GCalLogic.Cal> pickable = new java.util.ArrayList<>();
        final List<String> sameAsGoogle = new java.util.ArrayList<>();
    }

    /** Reads the phone calendars now. Throws SecurityException without calendar permission. */
    static PhoneCals readPhone(Context c) {
        PhoneCals out = new PhoneCals();
        String email = Core.prefs(c).getString("email", null);
        for (DeviceCalendar.Cal d : DeviceCalendar.listWritable(c)) {
            if (DeviceCalendarLogic.sameGoogleAccount(email, d.account, d.owner)) out.sameAsGoogle.add(d.label);
            else out.pickable.add(new GCalLogic.Cal(GCalLogic.deviceCalId(d.id), d.label, "", false));
        }
        return out;
    }

    /** {@code device:} ids that can be written right now (empty without permission). Never throws. */
    static Set<String> writableDeviceIds(Context c) {
        Set<String> s = new HashSet<>();
        if (!DeviceCalendar.connected(c)) return s;   // disconnected: nothing is writable, a phone default falls back to Google
        try { for (GCalLogic.Cal x : readPhone(c).pickable) s.add(x.id); } catch (Exception ignored) { }
        return s;
    }

    static Set<String> checked(Context c) {
        Set<String> s = new HashSet<>();
        try {
            JSONArray a = new JSONArray(Core.prefs(c).getString(P_CHECKED, "[]"));
            for (int i = 0; i < a.length(); i++) s.add(a.optString(i));
        } catch (Exception ignored) { }
        return s;
    }

    static String defaultId(Context c) { return Core.prefs(c).getString(P_DEFAULT, GCalLogic.PRIMARY); }

    static GCalLogic.Cal defaultCal(Context c) { return GCalLogic.defaultOf(all(c), defaultId(c)); }

    static List<GCalLogic.Cal> enabled(Context c) { return GCalLogic.enabled(all(c), checked(c), defaultId(c)); }

    static void saveList(Context c, List<GCalLogic.Cal> cals) {
        Core.prefs(c).edit().putString(P_LIST, GCalLogic.toCache(cals)).apply();
    }

    /** Saves the user's choice. The default is always checked. */
    static void saveChoice(Context c, Set<String> checked, String defaultId, Map<String, String> aliases) {
        Set<String> k = new HashSet<>(checked);
        k.add(defaultId);
        Core.prefs(c).edit()
            .putBoolean(P_ON, true)
            .putString(P_CHECKED, new JSONArray(k).toString())
            .putString(P_DEFAULT, defaultId)
            .putString(P_ALIAS, GCalLogic.aliasesJson(aliases))
            .apply();
    }

    /** A calendar turned out to be gone / not writable: forget its choice so the next recording is not routed there again. */
    static void forget(Context c, String calendarId) {
        if (calendarId == null || GCalLogic.PRIMARY.equals(calendarId)) return;
        Set<String> k = checked(c); k.remove(calendarId);
        SharedPreferences.Editor e = Core.prefs(c).edit().putString(P_CHECKED, new JSONArray(k).toString());
        if (calendarId.equals(defaultId(c))) e.putString(P_DEFAULT, GCalLogic.PRIMARY);
        e.apply();
    }

    /** «חזרה ליומן הראשי»: removes every choice and the cached list. Behaviour is then exactly as before this feature. */
    static void resetToPrimary(Context c) {
        SharedPreferences.Editor e = Core.prefs(c).edit();
        for (String k : ALL) e.remove(k);
        e.commit();
    }

    /** «נתק» on «יומן המכשיר» while a phone calendar was the default: the default goes back to Google «ראשי». The other picks stay. */
    static void defaultToPrimary(Context c) {
        Core.prefs(c).edit().putString(P_DEFAULT, GCalLogic.PRIMARY).apply();
    }

    /**
     * Google sign-out: the Google calendars (and their short names) belong to the account and go; the phone-calendar picks stay.
     * Nothing phone-related left = every choice is cleared, exactly the old behaviour.
     */
    static void keepPhoneOnly(Context c) {
        GCalLogic.Kept k = GCalLogic.keepPhoneOnly(checked(c), defaultId(c), GCalLogic.parseAliases(Core.prefs(c).getString(P_ALIAS, null)));
        if (!k.any) { resetToPrimary(c); return; }
        Core.prefs(c).edit()
            .remove(P_LIST)
            .putBoolean(P_ON, true)
            .putString(P_CHECKED, new JSONArray(k.checked).toString())
            .putString(P_DEFAULT, k.defaultId)
            .putString(P_ALIAS, GCalLogic.aliasesJson(k.aliases))
            .commit();
    }

    static final String LEGACY_DONE = "cal_dest_migrated";

    /**
     * ONCE: the old «יעד לפגישות = יומן המכשיר» becomes the default of «יומנים» (with the old single phone calendar in the saved phone calendars).
     * Runs when Settings opens and before a recording is routed, so nobody's meetings change calendar silently. {@code device_cal_id} /
     * {@code device_cal_name} / {@code device_cal_on} stay, because queue items of the old days still read them.
     * Not finished (the calendar permission is missing) = tried again later; the old pref is ignored by everything else meanwhile.
     */
    static void migrateLegacyDevice(Context c) {
        SharedPreferences p = Core.prefs(c);
        if (p.getBoolean(LEGACY_DONE, false)) return;
        try {
            String dest = p.getString(DeviceCalendar.PREF_DEST, DeviceCalendarLogic.GOOGLE);
            long id = p.getLong(DeviceCalendar.PREF_ID, -1L);
            boolean perm = DeviceCalendar.hasPermission(c);
            GCalLogic.Cal moved = null;
            boolean sameGoogle = false;
            if (DeviceCalendarLogic.DEVICE.equals(dest) && id > 0 && perm) {
                PhoneCals pc = readPhone(c);
                String want = GCalLogic.deviceCalId(id);
                for (GCalLogic.Cal x : pc.pickable) if (x.id.equals(want)) moved = x;
                for (DeviceCalendar.Cal d : DeviceCalendar.listWritable(c))
                    if (d.id == id && DeviceCalendarLogic.sameGoogleAccount(p.getString("email", null), d.account, d.owner)) sameGoogle = true;
            }
            DeviceCalendarLogic.LegacyMove m = DeviceCalendarLogic.legacyMove(dest, p.getBoolean(DeviceCalendar.PREF_ON, false), id, perm, moved != null, sameGoogle);
            if (!m.done) return;
            SharedPreferences.Editor e = p.edit().remove(DeviceCalendar.PREF_DEST).putBoolean(LEGACY_DONE, true);
            if (m.makeDefault && moved != null) {
                Set<String> k = checked(c); k.add(moved.id);
                e.putString(P_DEVICE, GCalLogic.toCache(GCalLogic.addDevice(GCalLogic.fromCache(p.getString(P_DEVICE, null)), moved)))
                    .putBoolean(P_ON, true)
                    .putString(P_CHECKED, new JSONArray(k).toString())
                    .putString(P_DEFAULT, moved.id);
            }
            e.commit();
        } catch (Exception ignored) { /* never break Settings or a recording: try again next time */ }
    }

    private GCalStore() {}
}
