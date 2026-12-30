package com.limelight.binding.audio;

import java.util.function.BooleanSupplier;

/**
 * Whether surround sound still gets out as it should. A TV that changes its mode as a game starts can drop HDMI for a
 * moment. Android then moves the sound to its own mixer, which is stereo, and leaves it there once HDMI is back, usually
 * under a new number. Only sound that's started again gets out of the mixer. This says when to do that: once for each
 * output, and not on the strength of a single look, which may have caught it on its way.
 *
 * <p>After Nightjar for Android 9b8287c41, without what Harbour doesn't use: it never asks for an output by name.
 */
public final class SurroundRoute {
    public static final long LOOK_MS = 1000;
    /** Until Android has said where the sound began. */
    public static final long FIRST_LOOK_MS = 100;

    private long next;
    /** The output it began on, or 0 before that's known. */
    private int first;
    /** It has been on another since. */
    private boolean moved;
    /** The output the last look would start it again for, and the last one it was started again for. */
    private int wanted, done;

    /** The sound has been started again. */
    public void restarted() {
        next = 0;
        first = wanted = 0;
        moved = false;
    }

    /** Whether it's time for another look. */
    public boolean due(long now) {
        if (now < next) {
            return false;
        }
        next = now + (first == 0 ? FIRST_LOOK_MS : LOOK_MS);
        return true;
    }

    /**
     * One look at where the sound is.
     *
     * @param at the output Android says it's on, or 0 if that has gone or it doesn't say
     * @param hdmi the HDMI outputs there are
     * @param direct whether surround sound can be sent out as it is, without the mixer. Only asked when it matters
     * @return whether to start the sound again
     */
    public boolean look(int at, int[] hdmi, BooleanSupplier direct) {
        if (first == 0) {
            first = at;
            return false;
        }
        moved |= at != 0 && at != first;

        int want = 0;
        if (at == 0) {
            // What it was on has gone, and there's another to go to
            if (hdmi.length > 0 && !has(hdmi, first)) {
                want = hdmi[hdmi.length - 1];
            }
        }
        else if (moved && at != done && has(hdmi, at) && direct.getAsBoolean()) {
            want = at;
        }

        boolean again = want != 0 && want != done && want == wanted;
        wanted = want;
        if (again) {
            done = want;
        }
        return again;
    }

    private static boolean has(int[] all, int one) {
        for (int i : all) {
            if (i == one) {
                return true;
            }
        }
        return false;
    }
}
