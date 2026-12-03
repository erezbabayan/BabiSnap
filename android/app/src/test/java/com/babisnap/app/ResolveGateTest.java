package com.babisnap.app;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class ResolveGateTest {
    @Test public void aFreshTicketIsValidUntilSomethingNewHappens() {
        ResolveGate gate = new ResolveGate();
        int t = gate.begin();
        assertTrue(gate.valid(t));
        assertTrue(gate.valid(gate.current()));
    }

    @Test public void cancelMakesTheTicketStale() {
        ResolveGate gate = new ResolveGate();
        int t = gate.begin();
        gate.cancel();
        assertFalse(gate.valid(t));
    }

    @Test public void aNewerLookupDropsTheOlderOne() {
        ResolveGate gate = new ResolveGate();
        int first = gate.begin();
        int second = gate.begin();
        assertFalse("a duplicate callback must not open a second card", gate.valid(first));
        assertTrue(gate.valid(second));
    }

    @Test public void cancelAfterStartThenRestartDoesNotReviveTheOldResult() {
        ResolveGate gate = new ResolveGate();
        int old = gate.begin();
        gate.cancel();
        int fresh = gate.begin();
        assertFalse(gate.valid(old));
        assertTrue(gate.valid(fresh));
    }

    /** The lookup runs on a worker, its result is posted to a queue, and the screen drains the queue later. */
    @Test public void aResultPostedAfterCancelIsDroppedAndTheLiveOneIsKept() throws Exception {
        ResolveGate gate = new ResolveGate();
        List<WhatsAppRecipients.Contact> book = Arrays.asList(
            new WhatsAppRecipients.Contact("תמרי", "תמרי", "", "",
                Arrays.asList(new WhatsAppRecipients.Phone("0501111111", false, true))));
        List<Runnable> uiQueue = new ArrayList<>();
        List<String> opened = new ArrayList<>();

        int stale = gate.begin();
        Thread a = new Thread(() -> {
            WhatsAppRecipients.Resolution r = WhatsAppRecipients.resolveHeard(
                Arrays.asList("וואטסאפ לתמרי מה שלומך"), "וואטסאפ לתמרי מה שלומך", book);
            synchronized (uiQueue) { uiQueue.add(() -> { if (gate.valid(stale)) opened.add("stale:" + r.command.name); }); }
        });
        a.start();
        a.join();
        gate.cancel(); // the user cancelled while the lookup was running

        int live = gate.begin();
        Thread b = new Thread(() -> {
            WhatsAppRecipients.Resolution r = WhatsAppRecipients.resolveHeard(
                Arrays.asList("וואטסאפ לתמרי מה שלומך"), "וואטסאפ לתמרי מה שלומך", book);
            synchronized (uiQueue) { uiQueue.add(() -> { if (gate.valid(live)) opened.add("live:" + r.command.name); }); }
        });
        b.start();
        b.join();

        synchronized (uiQueue) { for (Runnable r : uiQueue) r.run(); }
        assertEquals(Arrays.asList("live:תמרי"), opened);
    }
}
