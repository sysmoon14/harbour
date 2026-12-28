package com.limelight.binding.video;

/**
 * How the renderer waits for a free decoder input buffer. A frame waits for one in {@link #WAIT_STEP_US}
 * steps (rechecking recovery and shutdown between them) until {@link #HANG_MS}, when the decoder counts as
 * hung. Right after a frame is queued the renderer only takes a buffer that is already free (a prefetch):
 * that can run on the thread that receives the next frame's packets, and waiting there, with no frame
 * waiting for the buffer, would hold those packets in the socket. The next frame does the waiting instead.
 *
 * <p>From Nightjar for Android 5778ee8, without what Harbour doesn't use.
 */
public final class InputBufferWait {
    static final long WAIT_STEP_US = 1000;
    public static final long HANG_MS = 5000;

    private InputBufferWait() {}

    /** The dequeueInputBuffer timeout of one try. */
    public static long timeoutUs(boolean prefetch) {
        return prefetch ? 0 : WAIT_STEP_US;
    }

    /**
     * Whether to ask the decoder for a buffer again after {@code attempts} tries that found none,
     * {@code waitedMs} after the first: a prefetch once, a frame until the hang limit.
     */
    public static boolean askAgain(boolean prefetch, int attempts, long waitedMs) {
        return attempts == 0 || !prefetch && waitedMs < HANG_MS;
    }
}
