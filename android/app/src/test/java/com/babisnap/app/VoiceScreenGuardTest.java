package com.babisnap.app;

import static org.junit.Assert.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Test;

/** The listen dialog, a WhatsApp voice take, and the confirm card stay awake and ignore an outside tap. */
public class VoiceScreenGuardTest {
    @Test public void listenAndWhatsAppCardsKeepTheScreenOnAndIgnoreOutsideTaps() throws Exception {
        String voice = text("src/main/java/com/babisnap/app/VoiceActivity.java");

        String listen = between(voice, "private void beginListenUi()", "private void openSettings()");
        assertTrue(listen.contains("keepScreenOn(true)"));
        assertTrue(listen.contains("setFinishOnTouchOutside(false)"));

        String waCard = between(voice, "private void paintWaCard(", "private void openGroupShare()");
        assertTrue(waCard.contains("keepScreenOn(true)"));
        assertTrue(waCard.contains("setFinishOnTouchOutside(false)"));
        assertFalse(waCard.contains("setFinishOnTouchOutside(true)"));

        String done = between(voice, "private void done(String msg)", "private void startWaCaptureIfWanted()");
        assertTrue(done.contains("keepScreenOn(false)"));

        String destroy = between(voice, "protected void onDestroy()", "private void handleSpoken(");
        assertTrue(destroy.contains("keepScreenOn(false)"));

        String stop = between(voice, "protected void onStop()", "protected void onResume()");
        assertFalse(stop.contains("keepScreenOn"));
        assertTrue(stop.contains("else if (waPending) cancelWhatsApp"));
    }

    private static String between(String src, String start, String end) {
        int a = src.indexOf(start);
        int b = src.indexOf(end, a + start.length());
        assertTrue(start + " / " + end, a >= 0 && b > a);
        return src.substring(a, b);
    }

    private static String text(String path) throws Exception {
        return new String(Files.readAllBytes(Path.of(path)), StandardCharsets.UTF_8);
    }
}
