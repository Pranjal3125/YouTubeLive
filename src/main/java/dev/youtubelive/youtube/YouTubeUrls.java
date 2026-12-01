package dev.youtubelive.youtube;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parsing / normalization of YouTube channel and video URLs. */
public final class YouTubeUrls {

    public static final String BASE = "https://www.youtube.com";

    private static final Pattern CHANNEL_ID = Pattern.compile("UC[A-Za-z0-9_-]{22}");
    private static final Pattern HANDLE = Pattern.compile("[\\p{L}\\p{M}\\p{N}._\\-\u00B7]{3,100}");
    private static final Pattern LEGACY_NAME = Pattern.compile("[A-Za-z0-9._\\-]{1,100}");
    private static final Pattern[] VIDEO_ID_PATTERNS = {
            Pattern.compile("[?&]v=([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])"),
            Pattern.compile("youtu\\.be/([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])"),
            Pattern.compile("/(?:live|shorts|embed)/([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])")
    };

    private YouTubeUrls() {
    }

    /**
     * Converts "@handle", "handle", "UC...", "youtube.com/@handle", "https://www.youtube.com/channel/UC...",
     * "/c/name" or "/user/name" URLs into a canonical channel URL (e.g. https://www.youtube.com/@handle).
     */
    public static Optional<String> parseChannel(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String in = raw.trim();
        if (in.isEmpty() || in.length() > 300) {
            return Optional.empty();
        }
        if (in.startsWith("@")) {
            return handleUrl(in.substring(1));
        }
        if (CHANNEL_ID.matcher(in).matches()) {
            return Optional.of(BASE + "/channel/" + in);
        }
        String lower = in.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            if (lower.contains("youtube.com/")) {
                in = "https://" + in;
            } else {
                return handleUrl(in);
            }
        }
        URI uri;
        try {
            uri = new URI(in);
        } catch (URISyntaxException e) {
            return Optional.empty();
        }
        String host = uri.getHost();
        if (host == null || !isYouTubeHost(host) || uri.getPath() == null) {
            return Optional.empty();
        }
        String[] seg = Arrays.stream(uri.getPath().split("/")).filter(s -> !s.isEmpty()).toArray(String[]::new);
        if (seg.length == 0) {
            return Optional.empty();
        }
        if (seg[0].startsWith("@")) {
            return handleUrl(seg[0].substring(1));
        }
        if (seg.length >= 2) {
            String type = seg[0].toLowerCase(Locale.ROOT);
            switch (type) {
                case "channel" -> {
                    if (CHANNEL_ID.matcher(seg[1]).matches()) {
                        return Optional.of(BASE + "/channel/" + seg[1]);
                    }
                }
                case "c", "user" -> {
                    if (LEGACY_NAME.matcher(seg[1]).matches()) {
                        return Optional.of(BASE + "/" + type + "/" + seg[1]);
                    }
                }
                default -> {
                    return Optional.empty();
                }
            }
        }
        return Optional.empty();
    }

    /** The /live URL of a canonical channel URL. */
    public static String liveUrl(String channelUrl) {
        String base = channelUrl.endsWith("/") ? channelUrl.substring(0, channelUrl.length() - 1) : channelUrl;
        return base + "/live";
    }

    public static String watchUrl(String videoId) {
        return BASE + "/watch?v=" + videoId;
    }

    /** Validates a youtube.com / youtu.be stream link and normalizes it to https. */
    public static Optional<String> normalizeStreamUrl(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String in = raw.trim();
        if (in.isEmpty() || in.length() > 500) {
            return Optional.empty();
        }
        String lower = in.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            in = "https://" + in;
        }
        try {
            URI uri = new URI(in);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null || uri.getRawUserInfo() != null) {
                return Optional.empty();
            }
            if (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https")) {
                return Optional.empty();
            }
            String h = host.toLowerCase(Locale.ROOT);
            if (!isYouTubeHost(h) && !h.equals("youtu.be") && !h.equals("www.youtu.be")) {
                return Optional.empty();
            }
            String path = uri.getRawPath() == null ? "" : uri.getRawPath();
            String query = uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery();
            return Optional.of("https://" + h + path + query);
        } catch (URISyntaxException e) {
            return Optional.empty();
        }
    }

    /** Extracts the 11-char video id from a watch / youtu.be / live / shorts URL, or null. */
    public static String extractVideoId(String url) {
        if (url == null) {
            return null;
        }
        for (Pattern p : VIDEO_ID_PATTERNS) {
            Matcher m = p.matcher(url);
            if (m.find()) {
                return m.group(1);
            }
        }
        return null;
    }

    public static boolean looksLikeUrl(String s) {
        String l = s.toLowerCase(Locale.ROOT);
        return l.startsWith("http://") || l.startsWith("https://") || l.startsWith("www.")
                || l.startsWith("youtube.com") || l.startsWith("m.youtube.com") || l.startsWith("youtu.be");
    }

    private static boolean isYouTubeHost(String host) {
        String h = host.toLowerCase(Locale.ROOT);
        return h.equals("youtube.com") || h.endsWith(".youtube.com");
    }

    private static Optional<String> handleUrl(String handle) {
        if (!HANDLE.matcher(handle).matches()) {
            return Optional.empty();
        }
        return Optional.of(BASE + "/@" + URLEncoder.encode(handle, StandardCharsets.UTF_8));
    }
}
