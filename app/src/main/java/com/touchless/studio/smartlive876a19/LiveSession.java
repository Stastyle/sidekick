package com.touchless.studio.smartlive876a19;

import java.util.ArrayList;

/**
 * The meeting that is being recorded right now, shared by the recording service and the screens.
 * Everything is read and changed on the main thread, except level and recordedMs.
 */
final class LiveSession {
    static final int IDLE = 0, STARTING = 1, RECORDING = 2, PAUSED = 3, RECONNECTING = 4, FINISHING = 5;
    static final int CH_STATE = 1, CH_TRANSCRIPT = 2, CH_SEGMENTS = 4, CH_ALL = 7;

    interface Listener {
        void onLiveChanged(int changes);
    }

    private static final ArrayList<Listener> LISTENERS = new ArrayList<>();

    static int state = IDLE;
    static Meeting meeting;
    /** The words of the utterance being spoken right now. */
    static String interim = "";
    /** Why the last recording stopped by itself, for the banner; null when there is nothing to say. */
    static String error;
    static boolean errorIsKey;
    /** The meeting that just ended and was saved: the screen opens it once. */
    static String finishedId;
    /** A string resource to show once, for example that nothing was heard. */
    static int notice;

    /** The microphone level, 0 to 1. */
    static volatile float level;
    /** How much has been recorded, without the pauses. */
    static volatile long recordedMs;

    private LiveSession() {}

    static void add(Listener l) {
        if (!LISTENERS.contains(l)) LISTENERS.add(l);
    }

    static void remove(Listener l) {
        LISTENERS.remove(l);
    }

    static void changed(int changes) {
        for (Listener l : new ArrayList<>(LISTENERS)) l.onLiveChanged(changes);
    }

    static void begin(Meeting m) {
        meeting = m;
        interim = "";
        error = null;
        errorIsKey = false;
        finishedId = null;
        notice = 0;
        level = 0;
        recordedMs = 0;
        state = STARTING;
        changed(CH_ALL);
    }

    static void setState(int s) {
        if (state == s) return;
        state = s;
        changed(CH_STATE);
    }

    static void end(String savedId, int noticeRes) {
        meeting = null;
        interim = "";
        level = 0;
        state = IDLE;
        finishedId = savedId;
        notice = noticeRes;
        changed(CH_ALL);
    }
}
