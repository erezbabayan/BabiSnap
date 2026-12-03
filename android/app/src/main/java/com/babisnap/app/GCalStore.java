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
    static final String[] ALL = {P_ON, P_LIST, P_CHECKED, P_DEFAULT, P_ALIAS};

    /** True only when the user chose something beyond primary AND a calendar list is cached. Never makes a network call. */
    static boolean active(Context c) {
        if (!GCalLogic.FEATURE_AVAILABLE) return false;
        SharedPreferences p = Core.prefs(c);
        if (!p.getBoolean(P_ON, false) || p.getString("email", null) == null) return false;
        return GCalLogic.customised(enabled(c), defaultCal(c));
    }

    static List<GCalLogic.Cal> all(Context c) {
        SharedPreferences p = Core.prefs(c);
        return GCalLogic.withAliases(GCalLogic.fromCache(p.getString(P_LIST, null)), GCalLogic.parseAliases(p.getString(P_ALIAS, null)));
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

    private GCalStore() {}
}
