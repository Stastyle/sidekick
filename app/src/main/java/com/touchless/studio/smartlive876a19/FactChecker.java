package com.touchless.studio.smartlive876a19;

import java.util.List;

/**
 * A fact check that still gives an answer when Google Search cannot be used.
 *
 * Search grounding is not part of every API plan: with a free-tier key Google refuses the request
 * (HTTP 429, sometimes 400 or 403) while the same request without search works. So the check is tried
 * with search first and then from the model's own knowledge, and the outcome says which one it was.
 */
final class FactChecker {

    /** One fact-check request, with or without Google Search. */
    interface Call {
        Gemini.FactResult run(boolean search) throws Gemini.ApiException;
    }

    static final class Outcome {
        Gemini.FactResult result;
        /** Empty when the check ran as asked; otherwise why search was not used: NOTE_PLAN or NOTE_FAILED. */
        String note = "";
    }

    /** Google did not accept search for this key (quota or plan). */
    static final String NOTE_PLAN = "plan";
    /** The check with search gave no usable answer. */
    static final String NOTE_FAILED = "failed";
    /** After Google refused search for a key, later checks skip it for this long instead of failing first every time. */
    static final long PAUSE_MS = 10 * 60 * 1000L;

    private static volatile long pausedUntil;
    private static volatile int pausedFor;

    private FactChecker() {}

    /** Worker thread. */
    static Outcome check(final String key, final String model, final String language, final List<String> claims,
                         final String topic, boolean search) throws Gemini.ApiException {
        return check((key + '\n' + model).hashCode(), search, System.currentTimeMillis(),
                s -> Gemini.factCheck(key, model, language, claims, topic, s));
    }

    /** who = the key and model the pause belongs to; now = the clock in milliseconds. */
    static Outcome check(int who, boolean search, long now, Call call) throws Gemini.ApiException {
        Outcome o = new Outcome();
        boolean refused = false;
        if (search && who == pausedFor && now < pausedUntil) {
            o.note = NOTE_PLAN;
        } else if (search) {
            try {
                Gemini.FactResult grounded = call.run(true);
                if (!grounded.checks.isEmpty()) {
                    o.result = grounded;
                    return o;
                }
                o.note = NOTE_FAILED;
            } catch (Gemini.ApiException e) {
                if (e.code == 0) throw e; // no connection: asking again without search would fail the same way
                refused = e.code == 400 || e.code == 403 || e.code == 429;
                o.note = refused ? NOTE_PLAN : NOTE_FAILED;
            }
        }
        Gemini.FactResult plain = call.run(false);
        if (plain.checks.isEmpty()) throw new Gemini.ApiException(-1, "Gemini returned no verdicts");
        // Only search was refused (the same key just answered without it): leave search alone for a while.
        if (refused) {
            pausedFor = who;
            pausedUntil = now + PAUSE_MS;
        }
        o.result = plain;
        return o;
    }

    /** Tries search again on the next check. */
    static void forget() {
        pausedUntil = 0;
    }
}
