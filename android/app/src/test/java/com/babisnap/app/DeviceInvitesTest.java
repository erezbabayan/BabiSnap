package com.babisnap.app;

import static org.junit.Assert.*;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class DeviceInvitesTest {
    static final String OWNER = "erez@mashcal.example";

    @Test public void oneGuestRowPerPersonAndTheOrganizerFirst() {
        List<DeviceInvites.Row> r = DeviceInvites.rows(OWNER, Arrays.asList("tamar@example.com", "dani@example.com"), null);
        assertEquals(3, r.size());
        assertTrue(r.get(0).organizer);
        assertEquals(OWNER, r.get(0).email);
        assertFalse(r.get(1).organizer);
        assertEquals("tamar@example.com", r.get(1).email);
        assertEquals("dani@example.com", r.get(2).email);
    }

    @Test public void noGuestsNoRowsAndNoAttendeeData() {
        assertTrue(DeviceInvites.rows(OWNER, Collections.<String>emptyList(), null).isEmpty());
        assertTrue(DeviceInvites.rows(OWNER, null, null).isEmpty());
        assertFalse(DeviceInvites.hasGuests(OWNER, null));
        assertFalse(DeviceInvites.hasGuests(OWNER, Arrays.asList("", "not-an-address")));
        // inviting only yourself is no invitation
        assertFalse(DeviceInvites.hasGuests(OWNER, Collections.singletonList("EREZ@mashcal.example")));
    }

    @Test public void duplicatesAndTheOwnerAreDropped() {
        List<String> g = DeviceInvites.guests(OWNER, Arrays.asList(" Tamar@Example.com ", "tamar@example.com", "erez@MASHCAL.example", "dani@example.com", null, ""));
        assertEquals(Arrays.asList("Tamar@Example.com", "dani@example.com"), g);
    }

    @Test public void retryWritesOnlyWhatIsMissing() {
        // the first attempt got the organizer and tamar in before it failed
        List<DeviceInvites.Row> again = DeviceInvites.rows(OWNER, Arrays.asList("tamar@example.com", "dani@example.com"),
            Arrays.asList(OWNER, "TAMAR@example.com"));
        assertEquals(1, again.size());
        assertEquals("dani@example.com", again.get(0).email);
        assertFalse(again.get(0).organizer);
        // a complete event: a further retry writes nothing at all
        assertTrue(DeviceInvites.rows(OWNER, Arrays.asList("tamar@example.com", "dani@example.com"),
            Arrays.asList(OWNER, "tamar@example.com", "dani@example.com")).isEmpty());
    }

    @Test public void noOwnerAddressMeansNoOrganizerRow() {
        // the provider fills ORGANIZER from the calendar itself; BabiSnap only adds a row it can name
        List<DeviceInvites.Row> r = DeviceInvites.rows(null, Collections.singletonList("tamar@example.com"), null);
        assertEquals(1, r.size());
        assertFalse(r.get(0).organizer);
        assertNull(DeviceInvites.ownerEmail("", "Phone"));
        assertEquals(OWNER, DeviceInvites.ownerEmail(OWNER, "x"));
        assertEquals("a@b.co", DeviceInvites.ownerEmail("local", "a@b.co"));
    }
}
