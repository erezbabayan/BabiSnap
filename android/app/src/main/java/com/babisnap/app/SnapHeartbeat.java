package com.babisnap.app;

import android.content.Context;

import java.util.List;

/** One registry heartbeat per Jerusalem day, or immediately when app_version changes. No-op without a signed-in email. */
final class SnapHeartbeat {
    private static volatile boolean inFlight;

    /**
     * Returns immediately. The checks, the encrypted BabiTk store (Keystore) and the install id are read on a background thread,
     * so the recording screen reaches SpeechRecognizer.startListening without waiting for them.
     */
    static void onAppOpen(Context c) {
        final Context app = c.getApplicationContext();
        Thread t = new Thread(() -> {
            try { checkAndSend(app); } catch (Throwable ignored) { }
        }, "snap-heartbeat-check");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        try { t.start(); } catch (Throwable ignored) { }
    }

    private static void checkAndSend(Context app) {
        String email = SnapRegistry.normalizeEmail(Core.prefs(app).getString("email", null));
        if (!SnapRegistry.validEmail(email) || !SnapClient.configured()) return;
        String ver = SnapInstall.appVersion(app);
        long last = Core.prefs(app).getLong(SnapInstall.HB_AT, 0);
        String lastVer = Core.prefs(app).getString(SnapInstall.HB_VER, "");
        synchronized (SnapHeartbeat.class) {
            if (inFlight) return;
            if (!SnapRegistry.shouldHeartbeat(last, lastVer, ver, System.currentTimeMillis())) return;
            inFlight = true;
        }
        String installId = SnapInstall.id(app);
        List<String> sources = SnapRegistry.sources(true, BabiTk.hasToken(app));
        String device = SnapInstall.deviceLabel();
        try {
                SnapRegistry.PostResult r = SnapClient.post(email, installId, SnapRegistry.EVENT_HEARTBEAT, sources, ver, device);
                if (r != null && r.ok) {
                    Core.prefs(app).edit().putLong(SnapInstall.HB_AT, System.currentTimeMillis()).putString(SnapInstall.HB_VER, ver).apply();
                }
        } catch (Exception ignored) {
        } finally { inFlight = false; }
    }

    private SnapHeartbeat() {}
}
