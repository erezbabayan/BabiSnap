package com.babisnap.app;

import android.Manifest;
import android.content.ContentProviderOperation;
import android.content.ContentProviderResult;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.CalendarContract;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * On-device calendars via Calendar Provider (READ_CALENDAR / WRITE_CALENDAR).
 * No Microsoft Graph, MSAL, or network. A calendar synced by another app (Outlook included)
 * shows up here when that app has synced it to the phone. Guests are written as Attendees rows and the calendar's own
 * sync adapter sends the invitation; BabiSnap itself sends no mail on this path.
 */
final class DeviceCalendar {
    static final String PREF_DEST = "cal_dest";
    static final String PREF_ID = "device_cal_id";
    static final String PREF_NAME = "device_cal_name";
    static final String PREF_ON = "device_cal_on";

    static final String ERR_PERMISSION = GCalLogic.DEVICE_ERR_PERMISSION;
    static final String ERR_UNAVAILABLE = GCalLogic.DEVICE_ERR_UNAVAILABLE;
    static final String ERR_GONE = GCalLogic.DEVICE_ERR_GONE;
    static final String ERR_REJECTED = "היומן לא קיבל את האירוע.";
    static final String ERR_FAILED = "לא נרשם ביומן המכשיר.";

    static final class Cal {
        final long id;
        final String label;
        final boolean primary;
        final String account;   // ACCOUNT_NAME, may be "" (used only to spot the Google account BabiSnap already writes to)
        final String owner;     // OWNER_ACCOUNT, may be ""

        Cal(long id, String label, boolean primary) { this(id, label, primary, "", ""); }

        Cal(long id, String label, boolean primary, String account, String owner) {
            this.id = id;
            this.label = label;
            this.primary = primary;
            this.account = account == null ? "" : account;
            this.owner = owner == null ? "" : owner;
        }
    }

    static boolean hasPermission(Context c) {
        return c.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
            && c.checkSelfPermission(Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED;
    }

    /** User finished connect (permission + a chosen calendar id). */
    static boolean isReady(Context c) {
        return hasPermission(c)
            && Core.prefs(c).getBoolean(PREF_ON, false)
            && Core.prefs(c).getLong(PREF_ID, -1L) > 0;
    }

    static DeviceCalendarLogic.Route route(Context c) {
        String pref = Core.prefs(c).getString(PREF_DEST, DeviceCalendarLogic.GOOGLE);
        boolean ready = false;
        // Google (the default) must not touch Calendar Provider.
        if (DeviceCalendarLogic.DEVICE.equals(pref)) {
            ready = isReady(c);
            if (ready) {
                try {
                    if (!stillWritable(c, Core.prefs(c).getLong(PREF_ID, -1L))) ready = false;
                } catch (SecurityException e) {
                    ready = false;
                } catch (Exception ignored) { /* insert reports a provider failure */ }
            }
        }
        return DeviceCalendarLogic.route(pref, ready);
    }

    static String savedName(Context c) {
        String n = Core.prefs(c).getString(PREF_NAME, "");
        return n == null || n.isEmpty() ? "יומן" : n;
    }

    /** Visible calendars the user can insert into. Primary first, then by label. */
    static List<Cal> listWritable(Context c) {
        if (!hasPermission(c)) throw new SecurityException("calendar");
        String[] proj = {
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
            CalendarContract.Calendars.IS_PRIMARY,
            CalendarContract.Calendars.OWNER_ACCOUNT
        };
        String sel = CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL + ">=? AND ("
            + CalendarContract.Calendars.VISIBLE + "=1 OR " + CalendarContract.Calendars.VISIBLE + " IS NULL)";
        String[] args = {Integer.toString(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR)};
        List<Cal> out = new ArrayList<>();
        try (Cursor cur = c.getContentResolver().query(CalendarContract.Calendars.CONTENT_URI, proj, sel, args, null)) {
            if (cur == null) return out;
            int iId = cur.getColumnIndexOrThrow(CalendarContract.Calendars._ID);
            int iName = cur.getColumnIndexOrThrow(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME);
            int iAcct = cur.getColumnIndexOrThrow(CalendarContract.Calendars.ACCOUNT_NAME);
            int iAccess = cur.getColumnIndexOrThrow(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL);
            int iPrimary = cur.getColumnIndex(CalendarContract.Calendars.IS_PRIMARY);
            int iOwner = cur.getColumnIndex(CalendarContract.Calendars.OWNER_ACCOUNT);
            while (cur.moveToNext()) {
                int access = cur.isNull(iAccess) ? 0 : cur.getInt(iAccess);
                if (!DeviceCalendarLogic.writable(access)) continue;
                boolean primary = iPrimary >= 0 && !cur.isNull(iPrimary) && cur.getInt(iPrimary) == 1;
                String acct = cur.getString(iAcct);
                String owner = iOwner >= 0 && !cur.isNull(iOwner) ? cur.getString(iOwner) : "";
                out.add(new Cal(cur.getLong(iId),
                    DeviceCalendarLogic.calendarLabel(cur.getString(iName), acct), primary, acct, owner));
            }
        }
        out.sort((a, b) -> {
            if (a.primary != b.primary) return a.primary ? -1 : 1;
            return a.label.compareToIgnoreCase(b.label);
        });
        return out;
    }

    static boolean stillWritable(Context c, long id) {
        for (Cal cal : listWritable(c)) if (cal.id == id) return true;
        return false;
    }

    /**
     * Inserts one event into the selected calendar. Null = saved. Hebrew title, location and description
     * are passed through as Java strings; Calendar Provider stores them as UTF-8.
     * Guests: see {@link #insertInto(Context, long, JSONObject, String, String, List)}.
     */
    static String insert(Context c, JSONObject p, String spoken) { return insert(c, p, spoken, null); }

    static String insert(Context c, JSONObject p, String spoken, String clientId) {
        return insert(c, p, spoken, clientId, null).error;
    }

    static Saved insert(Context c, JSONObject p, String spoken, String clientId, List<String> emails) {
        if (!hasPermission(c)) return new Saved(ERR_PERMISSION, false);
        long id = Core.prefs(c).getLong(PREF_ID, -1L);
        if (!Core.prefs(c).getBoolean(PREF_ON, false) || id <= 0) return new Saved(ERR_UNAVAILABLE, false);
        return insertInto(c, id, p, spoken, clientId, emails);
    }

    /** Same insert into one given phone calendar (a named calendar from «יומנים»). Null = saved. */
    static String insertInto(Context c, long id, JSONObject p, String spoken, String clientId) {
        return insertInto(c, id, p, spoken, clientId, null).error;
    }

    /** Result of an insert. {@code error} null = the event is saved; {@code guestsFailed} = saved, but the guests could not be attached. */
    static final class Saved {
        final String error;
        final boolean guestsFailed;
        Saved(String error, boolean guestsFailed) { this.error = error; this.guestsFailed = guestsFailed; }
    }

    /**
     * Inserts the event and, when there are guests, one Attendees row per guest (REQUIRED / INVITED) plus the organizer row, and sets
     * HAS_ATTENDEE_DATA=1 — the calendar's sync adapter then sends the invitation. Event and rows go in one provider batch (the sync adapter
     * never sees an event without its guests). If the batch is refused the event is still saved without guests ({@code guestsFailed}).
     * Retry-safe: an event already carrying our marker is not inserted again; only the missing guest rows are added to it.
     */
    static Saved insertInto(Context c, long id, JSONObject p, String spoken, String clientId, List<String> emails) {
        if (!hasPermission(c)) return new Saved(ERR_PERMISSION, false);
        if (id <= 0) return new Saved(ERR_GONE, false);
        if (clientId != null && CalQueue.alreadySent(c, clientId)) return new Saved(null, false); // retry dedup
        try {
            if (!stillWritable(c, id)) return new Saved(ERR_GONE, false);
            String owner = ownerOf(c, id);
            boolean guests = DeviceInvites.hasGuests(owner, emails);
            long existing = clientId == null ? -1L : findByMarker(c, id, clientId);
            if (existing > 0) return new Saved(null, guests && !addMissingGuests(c, existing, owner, emails));
            DeviceCalendarLogic.Event ev = DeviceCalendarLogic.event(
                p.optString("title", ""), p.getString("startStr"), p.optInt("durationMin", 60),
                p.optBoolean("allDay", false), p.optString("location", ""), spoken);
            if (guests) {
                try {
                    ArrayList<ContentProviderOperation> ops = new ArrayList<>();
                    ops.add(ContentProviderOperation.newInsert(CalendarContract.Events.CONTENT_URI)
                        .withValues(eventValues(id, ev, clientId, true)).build());
                    for (DeviceInvites.Row r : DeviceInvites.rows(owner, emails, null)) {
                        ops.add(ContentProviderOperation.newInsert(CalendarContract.Attendees.CONTENT_URI)
                            .withValues(attendeeValues(r)).withValueBackReference(CalendarContract.Attendees.EVENT_ID, 0).build());
                    }
                    ContentProviderResult[] res = c.getContentResolver().applyBatch(CalendarContract.AUTHORITY, ops);
                    if (res != null && res.length == ops.size() && res[0] != null && res[0].uri != null) return new Saved(null, false);
                } catch (SecurityException e) {
                    return new Saved(ERR_PERMISSION, false);
                } catch (Exception ignored) {
                    // the batch rolls back as a whole; fall through: the meeting is never lost because of its guests
                }
                long again = findByMarker(c, id, clientId);   // a batch that applied but reported badly must not double the event
                if (again > 0) return new Saved(null, !addMissingGuests(c, again, owner, emails));
                Uri uri = c.getContentResolver().insert(CalendarContract.Events.CONTENT_URI, eventValues(id, ev, clientId, false));
                return uri == null ? new Saved(ERR_REJECTED, false) : new Saved(null, true);
            }
            Uri uri = c.getContentResolver().insert(CalendarContract.Events.CONTENT_URI, eventValues(id, ev, clientId, false));
            return new Saved(uri == null ? ERR_REJECTED : null, false);
        } catch (SecurityException e) {
            return new Saved(ERR_PERMISSION, false);
        } catch (Exception e) {
            return new Saved(ERR_FAILED, false);
        }
    }

    private static ContentValues eventValues(long calendarId, DeviceCalendarLogic.Event ev, String clientId, boolean hasAttendees) {
        ContentValues v = new ContentValues();
        v.put(CalendarContract.Events.CALENDAR_ID, calendarId);
        v.put(CalendarContract.Events.TITLE, ev.title);
        v.put(CalendarContract.Events.DESCRIPTION, CalQueueLogic.withDeviceMarker(ev.description, clientId));
        if (!ev.location.isEmpty()) v.put(CalendarContract.Events.EVENT_LOCATION, ev.location);
        v.put(CalendarContract.Events.DTSTART, ev.startMillis);
        v.put(CalendarContract.Events.DTEND, ev.endMillis);
        v.put(CalendarContract.Events.EVENT_TIMEZONE, ev.timeZone);
        if (!ev.allDay) v.put(CalendarContract.Events.EVENT_END_TIMEZONE, ev.timeZone);
        v.put(CalendarContract.Events.ALL_DAY, ev.allDay ? 1 : 0);
        v.put(CalendarContract.Events.STATUS, CalendarContract.Events.STATUS_CONFIRMED);
        v.put(CalendarContract.Events.HAS_ATTENDEE_DATA, hasAttendees ? 1 : 0);
        v.put(CalendarContract.Events.HAS_ALARM, 0);
        v.put(CalendarContract.Events.AVAILABILITY, CalendarContract.Events.AVAILABILITY_BUSY);
        return v;
    }

    private static ContentValues attendeeValues(DeviceInvites.Row r) {
        ContentValues a = new ContentValues();
        a.put(CalendarContract.Attendees.ATTENDEE_EMAIL, r.email);
        a.put(CalendarContract.Attendees.ATTENDEE_RELATIONSHIP, r.organizer
            ? CalendarContract.Attendees.RELATIONSHIP_ORGANIZER : CalendarContract.Attendees.RELATIONSHIP_ATTENDEE);
        a.put(CalendarContract.Attendees.ATTENDEE_TYPE, CalendarContract.Attendees.TYPE_REQUIRED);
        a.put(CalendarContract.Attendees.ATTENDEE_STATUS, r.organizer
            ? CalendarContract.Attendees.ATTENDEE_STATUS_ACCEPTED : CalendarContract.Attendees.ATTENDEE_STATUS_INVITED);
        return a;
    }

    /** The calendar's owner address (organizer of events created in it). Null when it is not an address. */
    private static String ownerOf(Context c, long calendarId) {
        String[] proj = {CalendarContract.Calendars.OWNER_ACCOUNT, CalendarContract.Calendars.ACCOUNT_NAME};
        try (Cursor cur = c.getContentResolver().query(android.content.ContentUris.withAppendedId(CalendarContract.Calendars.CONTENT_URI, calendarId),
                proj, null, null, null)) {
            if (cur != null && cur.moveToFirst()) return DeviceInvites.ownerEmail(cur.getString(0), cur.getString(1));
        } catch (Exception ignored) {}
        return null;
    }

    /** An event of ours (description marker) already in this calendar = the retry's earlier insert. -1 = none. */
    private static long findByMarker(Context c, long calendarId, String clientId) {
        String mark = CalQueueLogic.deviceMarker(clientId);
        if (mark.isEmpty()) return -1L;
        String sel = CalendarContract.Events.CALENDAR_ID + "=? AND " + CalendarContract.Events.DELETED + "=0 AND "
            + CalendarContract.Events.DESCRIPTION + " LIKE ?";
        String[] args = {Long.toString(calendarId), "%" + mark + "%"};
        try (Cursor cur = c.getContentResolver().query(CalendarContract.Events.CONTENT_URI,
                new String[]{CalendarContract.Events._ID}, sel, args, null)) {
            if (cur != null && cur.moveToFirst()) return cur.getLong(0);
        } catch (Exception ignored) {}
        return -1L;
    }

    /** Adds the guest rows an existing event is missing (nothing twice) and turns HAS_ATTENDEE_DATA on. True = the guests are there. */
    private static boolean addMissingGuests(Context c, long eventId, String owner, List<String> emails) {
        try {
            List<String> have = new ArrayList<>();
            try (Cursor cur = c.getContentResolver().query(CalendarContract.Attendees.CONTENT_URI,
                    new String[]{CalendarContract.Attendees.ATTENDEE_EMAIL}, CalendarContract.Attendees.EVENT_ID + "=?",
                    new String[]{Long.toString(eventId)}, null)) {
                while (cur != null && cur.moveToNext()) have.add(cur.getString(0));
            }
            List<DeviceInvites.Row> rows = DeviceInvites.rows(owner, emails, have);
            for (DeviceInvites.Row r : rows) {
                ContentValues a = attendeeValues(r);
                a.put(CalendarContract.Attendees.EVENT_ID, eventId);
                if (c.getContentResolver().insert(CalendarContract.Attendees.CONTENT_URI, a) == null) return false;
            }
            ContentValues ev = new ContentValues();
            ev.put(CalendarContract.Events.HAS_ATTENDEE_DATA, 1);
            c.getContentResolver().update(android.content.ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId), ev, null, null);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private DeviceCalendar() {}
}
