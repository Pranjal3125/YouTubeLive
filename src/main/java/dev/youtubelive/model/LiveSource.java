package dev.youtubelive.model;

/** Where the current live state came from. */
public enum LiveSource {
    /** Not live. */
    NONE,
    /** Detected from YouTube's real live state - ends only when YouTube says the stream ended. */
    AUTO,
    /** Started with /live - ends with /live off or after the quit grace period. */
    MANUAL
}
