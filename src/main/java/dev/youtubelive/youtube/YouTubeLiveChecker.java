package dev.youtubelive.youtube;

import dev.youtubelive.YouTubeLivePlugin;
import dev.youtubelive.config.PluginConfig;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Detects whether a YouTube channel is live by fetching its public /live page with Java's built-in
 * {@link HttpClient} (fully asynchronous - never touches the main thread). Uses no API key and no quota.
 *
 * <p>When a channel is live, https://www.youtube.com/@handle/live serves the watch page of the current
 * broadcast: canonical link = watch?v=ID and the player metadata contains "isLiveNow":true / "isLive":true.
 * When it is not live, the channel page (no watch canonical), a VOD or an upcoming stream ("isUpcoming":true)
 * is served instead.</p>
 */
public final class YouTubeLiveChecker implements AutoCloseable {

    private static final Pattern CANONICAL_WATCH = Pattern.compile(
            "<link\\s+rel=\"canonical\"\\s+href=\"https?://(?:www\\.|m\\.)?youtube\\.com/(?:watch\\?v=|live/)([A-Za-z0-9_-]{11})");
    private static final Pattern OG_URL_WATCH = Pattern.compile(
            "<meta\\s+property=\"og:url\"\\s+content=\"https?://(?:www\\.|m\\.)?youtube\\.com/(?:watch\\?v=|live/)([A-Za-z0-9_-]{11})");
    private static final Pattern VIDEO_DETAILS_ID = Pattern.compile(
            "\"videoDetails\"\\s*:\\s*\\{\\s*\"videoId\"\\s*:\\s*\"([A-Za-z0-9_-]{11})\"");
    private static final Pattern IS_LIVE_NOW_TRUE = Pattern.compile("\"isLiveNow\"\\s*:\\s*true");
    private static final Pattern VIDEO_DETAILS_IS_LIVE = Pattern.compile(
            "\"videoDetails\"\\s*:\\s*\\{[\\s\\S]{0,8000}?\"isLive\"\\s*:\\s*true");
    private static final Pattern IS_UPCOMING_TRUE = Pattern.compile("\"isUpcoming\"\\s*:\\s*true");

    private final YouTubeLivePlugin plugin;
    private final ExecutorService executor;
    private final HttpClient client;

    public YouTubeLiveChecker(YouTubeLivePlugin plugin) {
        this.plugin = plugin;
        AtomicInteger counter = new AtomicInteger();
        this.executor = Executors.newFixedThreadPool(2, r -> {
            Thread t = new Thread(r, "YouTubeLive-HTTP-" + counter.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
        this.client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(10))
                .executor(executor)
                .build();
    }

    /** Checks the given /live URL. The returned future always completes normally (errors => ERROR result). */
    public CompletableFuture<LiveCheckResult> check(String liveUrl) {
        PluginConfig.Detection d = plugin.pluginConfig().detection();
        HttpRequest request;
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(liveUrl))
                    .timeout(Duration.ofSeconds(d.requestTimeoutSeconds()))
                    .header("User-Agent", d.userAgent())
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", d.acceptLanguage())
                    .GET();
            if (!d.consentCookie().isBlank()) {
                builder.header("Cookie", d.consentCookie());
            }
            request = builder.build();
        } catch (IllegalArgumentException e) {
            return CompletableFuture.completedFuture(LiveCheckResult.error("invalid URL " + liveUrl));
        }
        try {
            return client.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                    .orTimeout(d.requestTimeoutSeconds() + 10L, TimeUnit.SECONDS)
                    .handle((response, error) -> {
                        if (error != null) {
                            Throwable cause = error.getCause() != null ? error.getCause() : error;
                            return LiveCheckResult.error(cause.getClass().getSimpleName() + ": " + cause.getMessage());
                        }
                        return interpret(response);
                    });
        } catch (Exception e) {
            return CompletableFuture.completedFuture(LiveCheckResult.error("request failed: " + e.getMessage()));
        }
    }

    private static LiveCheckResult interpret(HttpResponse<String> response) {
        String host = response.uri().getHost();
        if (host != null && host.startsWith("consent.")) {
            return LiveCheckResult.error("redirected to the cookie consent page (adjust detection.consent-cookie)");
        }
        int code = response.statusCode();
        if (code == 404) {
            return LiveCheckResult.notLive("channel not found (404)");
        }
        if (code != 200) {
            return LiveCheckResult.error("HTTP " + code);
        }
        return parse(response.body());
    }

    /** Parses a fetched /live page. Public for testing. */
    public static LiveCheckResult parse(String html) {
        if (html == null || html.isEmpty()) {
            return LiveCheckResult.error("empty response");
        }
        String videoId = firstGroup(CANONICAL_WATCH, html);
        if (videoId == null) {
            videoId = firstGroup(OG_URL_WATCH, html);
        }
        if (videoId == null) {
            // Not redirected to a watch page => channel home page => not live.
            if (html.contains("ytInitialData") || html.contains("\"channelMetadataRenderer\"")) {
                return LiveCheckResult.notLive("channel page");
            }
            return LiveCheckResult.error("unrecognized page");
        }
        String detailsId = firstGroup(VIDEO_DETAILS_ID, html);
        if (detailsId != null && !detailsId.equals(videoId)) {
            videoId = detailsId;
        }
        if (IS_LIVE_NOW_TRUE.matcher(html).find()) {
            return LiveCheckResult.live(videoId);
        }
        if (VIDEO_DETAILS_IS_LIVE.matcher(html).find() && !IS_UPCOMING_TRUE.matcher(html).find()) {
            return LiveCheckResult.live(videoId);
        }
        return LiveCheckResult.notLive("watch page is not live (upcoming or ended)");
    }

    private static String firstGroup(Pattern p, String s) {
        Matcher m = p.matcher(s);
        return m.find() ? m.group(1) : null;
    }

    @Override
    public void close() {
        try {
            client.shutdownNow();
        } catch (Throwable ignored) {
            // best effort
        }
        executor.shutdownNow();
    }
}
