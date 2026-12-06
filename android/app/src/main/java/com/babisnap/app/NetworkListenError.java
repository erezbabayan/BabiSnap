package com.babisnap.app;

/**
 * Whether a speech-recognizer error should stay on the in-app listen card
 * instead of opening the system Google dialog.
 * Codes match {@code android.speech.SpeechRecognizer} so JVM tests need no Android SDK.
 * Connectivity is not checked here: the app does not declare ACCESS_NETWORK_STATE.
 */
final class NetworkListenError {
    static final int ERROR_NETWORK_TIMEOUT = 1;
    static final int ERROR_NETWORK = 2;
    static final int ERROR_SERVER = 4;

    private NetworkListenError() {}

    static boolean stayInApp(int err) {
        return err == ERROR_NETWORK || err == ERROR_NETWORK_TIMEOUT || err == ERROR_SERVER;
    }
}
