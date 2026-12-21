package com.babisnap.app;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Short-lived in-memory contacts cache warmed on a background thread while the mic is open.
 * Privacy invariant: contacts live ONLY in RAM (never written to SharedPreferences, files, or logs)
 * and are only read when READ_CONTACTS is already granted.
 */
final class ContactsCache {
    static final long TTL_MS = 5 * 60 * 1000L;

    interface Loader<T> { List<T> load(); }

    /** Pure, unit-testable in-memory TTL slot (no Android dependencies). */
    static final class Slot<T> {
        private List<T> items;
        private long loadedAt;
        private final long ttlMs;

        Slot(long ttlMs) { this.ttlMs = ttlMs; }

        synchronized List<T> getIfFresh(long nowMs) {
            if (items == null) return null;
            if (nowMs < loadedAt || nowMs - loadedAt >= ttlMs) return null;
            return new ArrayList<>(items);
        }

        synchronized boolean isFresh(long nowMs) {
            return items != null && nowMs >= loadedAt && nowMs - loadedAt < ttlMs;
        }

        synchronized void put(List<T> list, long nowMs) {
            items = list == null ? new ArrayList<>() : new ArrayList<>(list);
            loadedAt = nowMs;
        }

        synchronized void clear() {
            items = null;
            loadedAt = 0L;
        }

        List<T> getOrLoad(long nowMs, Loader<T> loader) {
            List<T> hit = getIfFresh(nowMs);
            if (hit != null) return hit;
            List<T> loaded = loader.load();
            put(loaded, nowMs);
            return loaded == null ? new ArrayList<>() : new ArrayList<>(loaded);
        }
    }

    private static final Slot<ContactMatcher.Contact> INVITES = new Slot<>(TTL_MS);
    private static final Slot<WhatsAppRecipients.Contact> WA = new Slot<>(TTL_MS);
    private static final Slot<WhatsAppRecipients.Contact> CALL = new Slot<>(TTL_MS);
    private static final AtomicBoolean WARMING = new AtomicBoolean(false);

    /** Warms all in-memory contact lists on a low-priority daemon thread when READ_CONTACTS is already granted. */
    static void prewarm(Context c) {
        if (c == null) return;
        final Context app = c.getApplicationContext();
        if (app.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return;
        long now = System.currentTimeMillis();
        if (INVITES.isFresh(now) && CALL.isFresh(now) && WA.isFresh(now)) return;
        if (!WARMING.compareAndSet(false, true)) return;
        Thread t = new Thread(() -> {
            try {
                inviteContacts(app);
                callContacts(app);
                whatsAppContacts(app);
            } catch (Throwable ignored) {
                // fallback: direct load on demand when a command needs contacts
            } finally {
                WARMING.set(false);
            }
        }, "babisnap-contacts-warm");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        try { t.start(); } catch (Throwable ignored) { WARMING.set(false); }
    }

    static List<ContactMatcher.Contact> inviteContacts(Context c) {
        final Context app = c.getApplicationContext();
        return INVITES.getOrLoad(System.currentTimeMillis(), () -> ContactsSource.load(app));
    }

    static List<WhatsAppRecipients.Contact> whatsAppContacts(Context c) {
        final Context app = c.getApplicationContext();
        return whatsAppContacts(() -> WhatsAppContacts.load(app, true));
    }

    static List<WhatsAppRecipients.Contact> whatsAppContacts(Loader<WhatsAppRecipients.Contact> loader) {
        return WA.getOrLoad(System.currentTimeMillis(), loader);
    }

    static List<WhatsAppRecipients.Contact> callContacts(Context c) {
        final Context app = c.getApplicationContext();
        return callContacts(() -> WhatsAppContacts.load(app, false));
    }

    static List<WhatsAppRecipients.Contact> callContacts(Loader<WhatsAppRecipients.Contact> loader) {
        return CALL.getOrLoad(System.currentTimeMillis(), loader);
    }

    static void clear() {
        INVITES.clear();
        WA.clear();
        CALL.clear();
    }

    private ContactsCache() {}
}
