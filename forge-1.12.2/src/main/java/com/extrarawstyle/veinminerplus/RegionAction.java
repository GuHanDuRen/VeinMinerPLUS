package com.extrarawstyle.veinminerplus;

/**
 * Buttons in the region control screen, sent to the server as a packet action.
 */
public final class RegionAction {
    /** Start the registered region, or resume a paused one. */
    public static final int START = 0;
    /** Pause the running region; the box stays on screen. */
    public static final int PAUSE = 1;
    /** Drop the registered region and stop the run. */
    public static final int CLEAR = 2;

    private RegionAction() {
    }
}
