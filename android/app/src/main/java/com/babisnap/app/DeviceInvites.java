package com.babisnap.app;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Pure logic for guests of a phone-calendar event (no Android types) — unit-tested.
 * The phone calendar's own sync adapter (Outlook / Exchange / Google) sends the invitation once the event has Attendees rows
 * and HAS_ATTENDEE_DATA=1; BabiSnap never mails anyone from here.
 */
final class DeviceInvites {
    /** One Attendees row to write. {@code organizer} = the calendar's owner (relationship ORGANIZER, status ACCEPTED); a guest is REQUIRED / INVITED. */
    static final class Row {
        final String email;
        final boolean organizer;
        Row(String email, boolean organizer) { this.email = email; this.organizer = organizer; }
        @Override public String toString() { return (organizer ? "organizer:" : "guest:") + email; }
    }

    /** Trimmed, plausible, case-insensitively distinct addresses, without the calendar owner. Keeps the first spelling. */
    static List<String> guests(String ownerEmail, List<String> emails) {
        List<String> out = new ArrayList<>();
        if (emails == null) return out;
        Set<String> seen = new HashSet<>();
        String owner = key(ownerEmail);
        if (owner != null) seen.add(owner);
        for (String e : emails) {
            String k = key(e);
            if (k == null || !seen.add(k)) continue;
            out.add(e.trim());
        }
        return out;
    }

    /**
     * The rows still to insert. {@code existing} are the addresses the event already has (a retry after a partial write):
     * nothing is written twice. The organizer row (the owner, like the stock calendar app does) goes first and only when there are guests.
     */
    static List<Row> rows(String ownerEmail, List<String> emails, java.util.Collection<String> existing) {
        List<Row> out = new ArrayList<>();
        Set<String> have = new HashSet<>();
        if (existing != null) for (String e : existing) { String k = key(e); if (k != null) have.add(k); }
        List<String> guests = guests(ownerEmail, emails);
        if (guests.isEmpty()) return out;
        String owner = key(ownerEmail);
        if (owner != null && !have.contains(owner)) out.add(new Row(ownerEmail.trim(), true));
        for (String g : guests) if (!have.contains(key(g))) out.add(new Row(g, false));
        return out;
    }

    /** Does this guest list need attendee data at all? */
    static boolean hasGuests(String ownerEmail, List<String> emails) { return !guests(ownerEmail, emails).isEmpty(); }

    /** Calendar owner for the organizer row: OWNER_ACCOUNT, else the account name, only when it looks like an address. */
    static String ownerEmail(String ownerAccount, String accountName) {
        if (key(ownerAccount) != null) return ownerAccount.trim();
        if (key(accountName) != null) return accountName.trim();
        return null;
    }

    private static String key(String s) {
        if (s == null) return null;
        String t = s.trim().toLowerCase(Locale.ROOT);
        int at = t.indexOf('@');
        return at > 0 && at < t.length() - 1 && t.indexOf(' ') < 0 ? t : null;
    }

    private DeviceInvites() {}
}
