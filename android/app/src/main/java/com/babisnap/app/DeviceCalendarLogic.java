package com.babisnap.app;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * Pure decisions for writing a meeting into an Android calendar (Calendar Provider).
 * No Android types. Google stays the destination until the user picks the device calendar.
 * Labels are the calendar's own name; this class never adds "personal" / "work" wording.
 */
public final class DeviceCalendarLogic {
    public static final String GOOGLE = "google";
    public static final String DEVICE = "device";
    /** {@code CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR}: can insert events. */
    public static final int CONTRIBUTOR = 500;

    /**
     * The old «יעד לפגישות» (pref {@code cal_dest}) is gone: every meeting goes to the spoken calendar of «יומנים», or to its default.
     * What is left of the old setting is moved ONCE into «יומנים» by {@link #legacyMove}.
     */
    public static final class LegacyMove {
        /** True when the old setting can be dropped now (false = try again later, e.g. the calendar permission is missing). */
        public final boolean done;
        /** True when the saved phone calendar becomes the default calendar of «יומנים». */
        public final boolean makeDefault;
        LegacyMove(boolean done, boolean makeDefault) { this.done = done; this.makeDefault = makeDefault; }
    }

    /**
     * @param calDest      the old {@code cal_dest} value
     * @param connected    the old «device_cal_on» flag
     * @param savedId      the old single phone calendar ({@code device_cal_id}), or -1
     * @param permission   the calendar permission is granted now
     * @param pickable     that calendar is in the list of writable phone calendars of other accounts (shown in «יומנים»)
     * @param sameGoogle   that calendar belongs to the Google account BabiSnap writes to (it stays «כבר ב־Google», the default stays «ראשי»)
     */
    public static LegacyMove legacyMove(String calDest, boolean connected, long savedId, boolean permission, boolean pickable, boolean sameGoogle) {
        if (!DEVICE.equals(calDest)) return new LegacyMove(true, false);
        if (!connected || savedId <= 0) return new LegacyMove(true, false);
        if (!permission) return new LegacyMove(false, false);
        if (sameGoogle || !pickable) return new LegacyMove(true, false);
        return new LegacyMove(true, true);
    }

    public static boolean writable(int accessLevel) { return accessLevel >= CONTRIBUTOR; }

    /** Display name, with the account appended only so two calendars can be told apart. */
    public static String calendarLabel(String displayName, String accountName) {
        String name = displayName == null ? "" : displayName.trim();
        String acct = accountName == null ? "" : accountName.trim();
        if (name.isEmpty()) return acct.isEmpty() ? "יומן" : acct;
        if (acct.isEmpty() || name.equals(acct) || name.contains(acct)) return name;
        return name + " · " + acct;
    }

    /**
     * A phone calendar that belongs to the same Google account BabiSnap writes to (account or owner = that email) is the same
     * destination as Google: it is shown once (grey) and never written separately, so no meeting appears twice.
     */
    public static boolean sameGoogleAccount(String googleEmail, String accountName, String ownerAccount) {
        String g = email(googleEmail);
        if (g == null) return false;
        return g.equals(email(accountName)) || g.equals(email(ownerAccount));
    }

    private static String email(String s) {
        if (s == null) return null;
        String t = s.trim().toLowerCase(java.util.Locale.ROOT);
        int at = t.indexOf('@');
        return at > 0 && at < t.length() - 1 && t.indexOf(' ') < 0 ? t : null;
    }

    public static final class Event {
        public final String title, location, description, timeZone;
        public final boolean allDay;
        public final long startMillis, endMillis;

        Event(String title, String location, String description, String timeZone, boolean allDay, long startMillis, long endMillis) {
            this.title = title;
            this.location = location;
            this.description = description;
            this.timeZone = timeZone;
            this.allDay = allDay;
            this.startMillis = startMillis;
            this.endMillis = endMillis;
        }
    }

    private static final DateTimeFormatter IN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final ZoneId JERUSALEM = ZoneId.of("Asia/Jerusalem");

    /**
     * Timed events use Asia/Jerusalem. All-day events use UTC midnight, which is what Calendar Provider
     * requires ({@code ALL_DAY=1} and {@code EVENT_TIMEZONE=UTC}). {@code startStr} for an all-day event
     * may still carry a time; only the date is used. A non-positive duration becomes 60 minutes so the
     * provider accepts the row. Title and description are kept as Java strings (Hebrew included).
     */
    public static Event event(String title, String startStr, int durationMin, boolean allDay, String location, String spoken) {
        String t = title == null ? "" : title;
        String loc = location == null ? "" : location.trim();
        String desc = "נוצר בהכתבה: " + (spoken == null ? "" : spoken);
        if (allDay) {
            LocalDate day = LocalDate.parse(startStr.substring(0, 10));
            long s = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
            long e = day.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
            return new Event(t, loc, desc, "UTC", true, s, e);
        }
        int mins = durationMin < 1 ? 60 : durationMin;
        LocalDateTime start = LocalDateTime.parse(startStr, IN);
        long s = start.atZone(JERUSALEM).toInstant().toEpochMilli();
        long e = start.plusMinutes(mins).atZone(JERUSALEM).toInstant().toEpochMilli();
        return new Event(t, loc, desc, "Asia/Jerusalem", false, s, e);
    }

    private DeviceCalendarLogic() {}
}
