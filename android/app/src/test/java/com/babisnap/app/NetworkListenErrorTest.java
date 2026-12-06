package com.babisnap.app;

import static org.junit.Assert.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Test;

public class NetworkListenErrorTest {
    // android.speech.SpeechRecognizer, for assertions without the Android SDK.
    private static final int ERROR_NETWORK_TIMEOUT = 1;
    private static final int ERROR_NETWORK = 2;
    private static final int ERROR_AUDIO = 3;
    private static final int ERROR_SERVER = 4;
    private static final int ERROR_CLIENT = 5;
    private static final int ERROR_SPEECH_TIMEOUT = 6;
    private static final int ERROR_NO_MATCH = 7;
    private static final int ERROR_RECOGNIZER_BUSY = 8;
    private static final int ERROR_INSUFFICIENT_PERMISSIONS = 9;
    private static final int ERROR_SERVER_DISCONNECTED = 11;

    @Test public void networkAndServerErrorsStayOnTheInAppCard() {
        assertTrue(NetworkListenError.stayInApp(ERROR_NETWORK));
        assertTrue(NetworkListenError.stayInApp(ERROR_NETWORK_TIMEOUT));
        assertTrue(NetworkListenError.stayInApp(ERROR_SERVER));
        assertTrue(NetworkListenError.stayInApp(NetworkListenError.ERROR_NETWORK));
        assertTrue(NetworkListenError.stayInApp(NetworkListenError.ERROR_NETWORK_TIMEOUT));
        assertTrue(NetworkListenError.stayInApp(NetworkListenError.ERROR_SERVER));
    }

    @Test public void otherErrorsDoNotStayOnTheInAppCard() {
        assertFalse(NetworkListenError.stayInApp(ERROR_NO_MATCH));
        assertFalse(NetworkListenError.stayInApp(ERROR_SPEECH_TIMEOUT));
        assertFalse(NetworkListenError.stayInApp(ERROR_CLIENT));
        assertFalse(NetworkListenError.stayInApp(ERROR_RECOGNIZER_BUSY));
        assertFalse(NetworkListenError.stayInApp(ERROR_AUDIO));
        assertFalse(NetworkListenError.stayInApp(ERROR_INSUFFICIENT_PERMISSIONS));
        assertFalse(NetworkListenError.stayInApp(ERROR_SERVER_DISCONNECTED));
        assertFalse(NetworkListenError.stayInApp(0));
        assertFalse(NetworkListenError.stayInApp(-1));
    }

    @Test public void helperCodesMatchSpeechRecognizer() {
        assertEquals(1, NetworkListenError.ERROR_NETWORK_TIMEOUT);
        assertEquals(2, NetworkListenError.ERROR_NETWORK);
        assertEquals(4, NetworkListenError.ERROR_SERVER);
    }

    @Test public void voiceActivityRoutesNetworkErrorsToTheInAppCard() throws Exception {
        String voice = new String(Files.readAllBytes(
            Path.of("src/main/java/com/babisnap/app/VoiceActivity.java")), StandardCharsets.UTF_8);
        String onError = between(voice, "public void onError(int err)", "public void onPartialResults");
        assertTrue(onError.contains("NetworkListenError.stayInApp(err)"));
        assertTrue(onError.contains("showNetworkError()"));
        assertTrue(onError.contains("לא נשמע דיבור"));
        assertTrue("non-network errors still open the Google dialog",
            onError.contains("else if (NetworkListenError.stayInApp(err)) showNetworkError();")
                && onError.contains("else systemDialog();"));

        String listen = between(voice, "private void listen(boolean isRetry)", "public void onReadyForSpeech");
        assertTrue(listen.contains("hideNetworkError()"));

        String begin = between(voice, "private void beginListenUi()", "private void openSettings()");
        assertTrue(begin.contains("R.id.retry"));
        assertTrue(begin.contains("listen(true)"));
    }

    private static String between(String src, String start, String end) {
        int a = src.indexOf(start);
        int b = src.indexOf(end, a + start.length());
        assertTrue(start + " / " + end, a >= 0 && b > a);
        return src.substring(a, b);
    }
}
