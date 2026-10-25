package com.extrarawstyle.veinminerplus;

/**
 * Lifecycle of a region selection, kept in sync between client and server.
 *
 * <p>Both corners only register the box ({@link #CONFIRMED}); the chain-key
 * chord then starts it. A region pauses when it reaches a block the held tool
 * cannot break, and the next chord resume either retries or skips that block.</p>
 */
public enum RegionPhase {
    NONE,
    CONFIRMED,
    RUNNING,
    PAUSED;

    public int id() {
        return ordinal();
    }

    public static RegionPhase fromId(int id) {
        RegionPhase[] phases = values();
        return id >= 0 && id < phases.length ? phases[id] : NONE;
    }

    public boolean showBox() {
        return this != NONE;
    }

    public String translationKey() {
        return "screen.veinminerplus.region.phase." + name().toLowerCase(java.util.Locale.ROOT);
    }
}
