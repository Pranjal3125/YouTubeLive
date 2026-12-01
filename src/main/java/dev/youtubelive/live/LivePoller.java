package dev.youtubelive.live;

import dev.youtubelive.YouTubeLivePlugin;
import dev.youtubelive.config.PluginConfig;
import dev.youtubelive.model.Streamer;
import dev.youtubelive.youtube.LiveCheckResult;
import dev.youtubelive.youtube.YouTubeUrls;
import org.bukkit.Bukkit;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

/**
 * Asynchronous polling loop. Runs on a Bukkit async timer; HTTP requests are non-blocking and results are handed
 * back to the main thread for state changes. Overlapping cycles are prevented and concurrency is bounded.
 */
public final class LivePoller {

    private record Target(UUID uuid, String name, String liveUrl) {
    }

    private final YouTubeLivePlugin plugin;
    private final AtomicBoolean inFlight = new AtomicBoolean(false);
    private volatile boolean stopped;
    private BukkitTask task;

    public LivePoller(YouTubeLivePlugin plugin) {
        this.plugin = plugin;
    }

    public void start() {
        PluginConfig.Detection d = plugin.pluginConfig().detection();
        if (!d.enabled()) {
            plugin.getLogger().info("Automatic YouTube live detection is disabled (detection.enabled=false).");
            return;
        }
        long period = d.checkIntervalSeconds() * 20L;
        this.task = Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, this::pollAll, 100L, period);
    }

    public void stop() {
        stopped = true;
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    /** Immediately checks one streamer (e.g. right after /live setchannel). */
    public void checkNow(UUID uuid) {
        if (stopped || !plugin.pluginConfig().detection().enabled()) {
            return;
        }
        Streamer s = plugin.dataStore().get(uuid);
        if (s == null || s.channelUrl() == null) {
            return;
        }
        Target t = new Target(uuid, s.displayNameOrName(), YouTubeUrls.liveUrl(s.channelUrl()));
        plugin.checker().check(t.liveUrl()).thenAccept(r -> dispatch(t, r));
    }

    private void pollAll() {
        if (stopped || !inFlight.compareAndSet(false, true)) {
            return;
        }
        try {
            List<Target> targets = plugin.dataStore().all().stream()
                    .filter(s -> s.channelUrl() != null)
                    .map(s -> new Target(s.uuid(), s.displayNameOrName(), YouTubeUrls.liveUrl(s.channelUrl())))
                    .toList();
            if (targets.isEmpty()) {
                inFlight.set(false);
                return;
            }
            int lanes = Math.min(plugin.pluginConfig().detection().maxConcurrentRequests(), targets.size());
            List<CompletableFuture<Void>> chains = new ArrayList<>(lanes);
            for (int lane = 0; lane < lanes; lane++) {
                CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
                for (int i = lane; i < targets.size(); i += lanes) {
                    Target t = targets.get(i);
                    chain = chain.thenCompose(v -> {
                        if (stopped) {
                            return CompletableFuture.completedFuture(null);
                        }
                        return plugin.checker().check(t.liveUrl())
                                .thenAccept(r -> dispatch(t, r))
                                .exceptionally(ex -> {
                                    plugin.getLogger().log(Level.FINE, "Check failed for " + t.name(), ex);
                                    return null;
                                });
                    });
                }
                chains.add(chain);
            }
            CompletableFuture.allOf(chains.toArray(CompletableFuture[]::new))
                    .whenComplete((v, ex) -> inFlight.set(false));
        } catch (Throwable t) {
            inFlight.set(false);
            plugin.getLogger().log(Level.WARNING, "Polling cycle failed", t);
        }
    }

    private void dispatch(Target target, LiveCheckResult result) {
        if (plugin.pluginConfig().detection().debug()) {
            plugin.getLogger().info("[debug] " + target.name() + " (" + target.liveUrl() + ") -> "
                    + result.status() + (result.videoId() != null ? " " + result.videoId() : "") + " [" + result.detail() + "]");
        }
        if (!plugin.isEnabled()) {
            return;
        }
        try {
            Bukkit.getScheduler().runTask(plugin, () -> plugin.liveManager().applyCheckResult(target.uuid(), result));
        } catch (IllegalPluginAccessException ignored) {
            // plugin is disabling
        }
    }
}
