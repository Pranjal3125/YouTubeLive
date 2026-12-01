package dev.youtubelive.youtube;

/** Result of a single live check. */
public record LiveCheckResult(Status status, String videoId, String detail) {

    public enum Status {
        /** The channel is broadcasting right now. */
        LIVE,
        /** The channel is definitely not live (channel page, VOD, upcoming premiere/stream). */
        NOT_LIVE,
        /** Unknown (network error, rate limit, consent wall...). State is left unchanged. */
        ERROR
    }

    public static LiveCheckResult live(String videoId) {
        return new LiveCheckResult(Status.LIVE, videoId, "live");
    }

    public static LiveCheckResult notLive(String detail) {
        return new LiveCheckResult(Status.NOT_LIVE, null, detail);
    }

    public static LiveCheckResult error(String detail) {
        return new LiveCheckResult(Status.ERROR, null, detail);
    }

    /** https://www.youtube.com/watch?v=VIDEO_ID (only valid when LIVE). */
    public String watchUrl() {
        return videoId == null ? null : YouTubeUrls.watchUrl(videoId);
    }
}
