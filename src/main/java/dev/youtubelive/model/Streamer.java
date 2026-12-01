package dev.youtubelive.model;

import java.util.UUID;

/**
 * A registered YouTube streamer. Mutated only on the main server thread; fields are volatile so that
 * PlaceholderAPI requests coming from other threads (e.g. TAB) always read consistent values.
 */
public final class Streamer {

    private final UUID uuid;
    private volatile String lastKnownName;
    private volatile String displayName;
    private volatile String channelUrl;

    private volatile boolean live;
    private volatile LiveSource source = LiveSource.NONE;
    private volatile String streamUrl;
    private volatile long liveSince;

    /** Video id ("*" = any) that auto-detection must not re-announce after /live off. */
    private volatile String suppressedVideoId;
    /** Epoch millis when suppression expires (0 = until the broadcast ends). */
    private volatile long suppressedUntil;

    // Transient runtime counters (main thread only, not persisted)
    private int offlineStrikes;
    private int errorStreak;

    public Streamer(UUID uuid) {
        this.uuid = uuid;
    }

    public UUID uuid() {
        return uuid;
    }

    public String lastKnownName() {
        return lastKnownName;
    }

    public void setLastKnownName(String lastKnownName) {
        this.lastKnownName = lastKnownName;
    }

    public String displayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    /** Display name, falling back to the last known Minecraft name. */
    public String displayNameOrName() {
        String dn = displayName;
        if (dn != null && !dn.isBlank()) {
            return dn;
        }
        String name = lastKnownName;
        if (name != null && !name.isBlank()) {
            return name;
        }
        return uuid.toString().substring(0, 8);
    }

    public String channelUrl() {
        return channelUrl;
    }

    public void setChannelUrl(String channelUrl) {
        this.channelUrl = channelUrl;
    }

    public boolean isLive() {
        return live;
    }

    public void setLive(boolean live) {
        this.live = live;
    }

    public LiveSource source() {
        return source;
    }

    public void setSource(LiveSource source) {
        this.source = source == null ? LiveSource.NONE : source;
    }

    /** True if the current live session was started manually with /live. */
    public boolean isManualOverride() {
        return live && source == LiveSource.MANUAL;
    }

    public String streamUrl() {
        return streamUrl;
    }

    public void setStreamUrl(String streamUrl) {
        this.streamUrl = streamUrl;
    }

    public long liveSince() {
        return liveSince;
    }

    public void setLiveSince(long liveSince) {
        this.liveSince = liveSince;
    }

    public String suppressedVideoId() {
        return suppressedVideoId;
    }

    public void setSuppressedVideoId(String suppressedVideoId) {
        this.suppressedVideoId = suppressedVideoId;
    }

    public long suppressedUntil() {
        return suppressedUntil;
    }

    public void setSuppressedUntil(long suppressedUntil) {
        this.suppressedUntil = suppressedUntil;
    }

    /** Clears /live off suppression. Returns true if something was cleared. */
    public boolean clearSuppression() {
        boolean had = suppressedVideoId != null || suppressedUntil != 0;
        suppressedVideoId = null;
        suppressedUntil = 0;
        return had;
    }

    /** Stream URL when live, otherwise the channel URL (may be null). */
    public String currentUrl() {
        String stream = streamUrl;
        if (live && stream != null) {
            return stream;
        }
        return channelUrl;
    }

    public int incrementOfflineStrikes() {
        return ++offlineStrikes;
    }

    public void resetOfflineStrikes() {
        offlineStrikes = 0;
    }

    public int incrementErrorStreak() {
        return ++errorStreak;
    }

    public void resetErrorStreak() {
        errorStreak = 0;
    }
}
