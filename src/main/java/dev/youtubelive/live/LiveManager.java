package dev.youtubelive.live;

import dev.youtubelive.YouTubeLivePlugin;
import dev.youtubelive.config.PluginConfig;
import dev.youtubelive.gui.StreamsGui;
import dev.youtubelive.hook.LiveTagHook;
import dev.youtubelive.model.LiveSource;
import dev.youtubelive.model.Streamer;
import dev.youtubelive.storage.DataStore;
import dev.youtubelive.youtube.LiveCheckResult;
import dev.youtubelive.youtube.YouTubeUrls;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Central live-state machine. All methods must be called on the main server thread.
 * <ul>
 *     <li>OFFLINE -> LIVE triggers exactly one start announcement and one reminder timer per UUID.</li>
 *     <li>Already-live updates (reconnects, consecutive polls, manual re-runs) never re-announce.</li>
 *     <li>AUTO streams ignore Minecraft disconnects entirely; MANUAL streams use a quit grace period.</li>
 * </ul>
 */
public final class LiveManager {

    public enum ManualResult { STARTED, UPDATED, NO_URL }

    private enum EndReason { COMMAND, STREAM_ENDED, GRACE_EXPIRED }

    private final YouTubeLivePlugin plugin;
    private final Map<UUID, BukkitTask> reminderTasks = new HashMap<>();
    private final Map<UUID, BukkitTask> graceTasks = new HashMap<>();

    public LiveManager(YouTubeLivePlugin plugin) {
        this.plugin = plugin;
    }

    private PluginConfig cfg() {
        return plugin.pluginConfig();
    }

    private DataStore store() {
        return plugin.dataStore();
    }

    // ------------------------------------------------------------------ startup / reload

    /**
     * Re-creates runtime state from data.yml after enable/reload: reminder timers for live streamers (no start
     * broadcast), grace countdowns for manual streamers who are not online, and LuckPerms tag sync.
     *
     * @param previousHook if the LuckPerms settings changed on reload, the old hook (its tags are removed first)
     */
    public void restoreState(LiveTagHook previousHook) {
        LiveTagHook hook = plugin.tagHook();
        for (Streamer s : store().all()) {
            UUID id = s.uuid();
            boolean live = s.isLive();
            if (previousHook != null && previousHook != hook) {
                previousHook.apply(id, false).whenComplete((v, ex) -> hook.apply(id, live));
            } else {
                hook.apply(id, live);
            }
            if (live) {
                startReminder(s);
                if (s.source() == LiveSource.MANUAL && cfg().autoOffOnQuitManual() && Bukkit.getPlayer(id) == null) {
                    beginQuitGrace(s);
                }
            }
        }
    }

    // ------------------------------------------------------------------ manual mode

    public ManualResult startManual(Player player, String displayName, String explicitUrl) {
        UUID id = player.getUniqueId();
        Streamer s = store().getOrCreate(id, player.getName());
        String url = explicitUrl;
        if (url == null) {
            if (s.isLive() && s.streamUrl() != null) {
                url = s.streamUrl();
            } else if (s.channelUrl() != null) {
                url = YouTubeUrls.liveUrl(s.channelUrl());
            }
        }
        if (url == null) {
            return ManualResult.NO_URL;
        }
        s.setDisplayName(displayName);
        s.setLastKnownName(player.getName());
        cancelGrace(id);

        if (s.isLive()) {
            // Already live: update info silently - never re-announce.
            if (explicitUrl != null) {
                s.setStreamUrl(explicitUrl);
            }
            store().saveAsync();
            plugin.tagHook().apply(id, true);
            refreshOpenGuis();
            return ManualResult.UPDATED;
        }
        s.clearSuppression();
        goLive(s, LiveSource.MANUAL, url);
        return ManualResult.STARTED;
    }

    /** /live off. Returns false if the player was not live. */
    public boolean stopByCommand(Player player) {
        Streamer s = store().get(player.getUniqueId());
        if (s == null || !s.isLive()) {
            return false;
        }
        if (s.channelUrl() != null) {
            String videoId = YouTubeUrls.extractVideoId(s.streamUrl());
            int cooldown = cfg().offSuppressCooldownMinutes();
            s.setSuppressedVideoId(videoId != null ? videoId : "*");
            s.setSuppressedUntil(cooldown > 0 ? System.currentTimeMillis() + cooldown * 60_000L : 0L);
        }
        endLive(s, EndReason.COMMAND);
        return true;
    }

    // ------------------------------------------------------------------ automatic detection

    public void applyCheckResult(UUID id, LiveCheckResult result) {
        Streamer s = store().get(id);
        if (s == null || s.channelUrl() == null) {
            return;
        }
        switch (result.status()) {
            case ERROR -> {
                int streak = s.incrementErrorStreak();
                if (cfg().detection().debug()) {
                    plugin.getLogger().info("[debug] check failed for " + s.displayNameOrName() + ": " + result.detail());
                } else if (streak == 5) {
                    plugin.getLogger().warning("Could not check " + s.channelUrl() + " 5 times in a row ("
                            + result.detail() + "). Live state is kept unchanged until checks succeed again.");
                }
            }
            case NOT_LIVE -> {
                s.resetErrorStreak();
                boolean changed = s.clearSuppression(); // broadcast ended -> next stream may announce again
                if (s.isLive() && s.source() == LiveSource.AUTO) {
                    int strikes = s.incrementOfflineStrikes();
                    if (strikes >= cfg().detection().offlineConfirmations()) {
                        endLive(s, EndReason.STREAM_ENDED);
                        return;
                    }
                }
                if (changed) {
                    store().saveAsync();
                }
            }
            case LIVE -> {
                s.resetErrorStreak();
                s.resetOfflineStrikes();
                if (isSuppressed(s, result.videoId())) {
                    return;
                }
                String url = result.watchUrl();
                if (s.isLive()) {
                    boolean changed = false;
                    if (s.source() == LiveSource.MANUAL) {
                        // YouTube confirms the stream: hand over to auto mode (disconnects no longer matter).
                        s.setSource(LiveSource.AUTO);
                        cancelGrace(id);
                        changed = true;
                    }
                    if (!url.equals(s.streamUrl())) {
                        s.setStreamUrl(url);
                        changed = true;
                    }
                    if (changed) {
                        store().saveAsync();
                        refreshOpenGuis();
                    }
                    return;
                }
                goLive(s, LiveSource.AUTO, url);
                Player online = Bukkit.getPlayer(id);
                if (online != null) {
                    plugin.text().send(online, "auto-detected", plugin.text().streamerResolver(s.displayNameOrName(), url, true));
                }
            }
        }
    }

    private boolean isSuppressed(Streamer s, String videoId) {
        String suppressed = s.suppressedVideoId();
        if (suppressed == null) {
            return false;
        }
        long until = s.suppressedUntil();
        if (until > 0 && System.currentTimeMillis() >= until) {
            s.clearSuppression();
            store().saveAsync();
            return false;
        }
        if (suppressed.equals("*") || suppressed.equals(videoId)) {
            return true;
        }
        // A different broadcast started -> it is a new stream.
        s.clearSuppression();
        store().saveAsync();
        return false;
    }

    // ------------------------------------------------------------------ join / quit

    public void handleJoin(Player player) {
        Streamer s = store().get(player.getUniqueId());
        if (s == null) {
            return;
        }
        if (!player.getName().equals(s.lastKnownName())) {
            s.setLastKnownName(player.getName());
            store().saveAsync();
        }
        boolean wasInGrace = cancelGrace(player.getUniqueId());
        plugin.tagHook().apply(player.getUniqueId(), s.isLive());
        if (s.isLive() && wasInGrace) {
            plugin.text().send(player, "welcome-back");
        }
    }

    public void handleQuit(Player player) {
        Streamer s = store().get(player.getUniqueId());
        if (s == null || !s.isLive()) {
            return;
        }
        // AUTO streams: ignore disconnects completely - YouTube's state is the source of truth.
        if (s.source() == LiveSource.MANUAL && cfg().autoOffOnQuitManual()) {
            beginQuitGrace(s);
        }
    }

    private void beginQuitGrace(Streamer s) {
        UUID id = s.uuid();
        cancelGrace(id);
        int seconds = cfg().manualGraceSeconds();
        if (seconds <= 0) {
            endLive(s, EndReason.GRACE_EXPIRED);
            return;
        }
        BukkitTask task = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            graceTasks.remove(id);
            Streamer current = store().get(id);
            if (current != null && current.isLive() && current.source() == LiveSource.MANUAL && Bukkit.getPlayer(id) == null) {
                endLive(current, EndReason.GRACE_EXPIRED);
            }
        }, seconds * 20L);
        graceTasks.put(id, task);
        plugin.getLogger().info(s.displayNameOrName() + " left while in manual live mode - keeping live status for "
                + seconds + "s in case they reconnect.");
    }

    private boolean cancelGrace(UUID id) {
        BukkitTask task = graceTasks.remove(id);
        if (task != null) {
            task.cancel();
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ transitions

    private void goLive(Streamer s, LiveSource source, String url) {
        UUID id = s.uuid();
        s.setLive(true);
        s.setSource(source);
        s.setStreamUrl(url);
        s.setLiveSince(System.currentTimeMillis());
        s.resetOfflineStrikes();
        s.clearSuppression();
        store().saveAsync();

        plugin.tagHook().apply(id, true);
        PluginConfig.Announcements a = cfg().announcements();
        if (a.startEnabled()) {
            plugin.text().broadcast(a.startMessage(), plugin.text().streamerResolver(s.displayNameOrName(), url, true));
            if (a.soundEnabled() && a.sound() != null) {
                for (Player p : Bukkit.getOnlinePlayers()) {
                    p.playSound(a.sound());
                }
            }
        }
        startReminder(s);
        refreshOpenGuis();
        plugin.getLogger().info(s.displayNameOrName() + " is now LIVE (" + source.name().toLowerCase() + "): " + url);
    }

    private void endLive(Streamer s, EndReason reason) {
        UUID id = s.uuid();
        cancelReminder(id);
        cancelGrace(id);
        s.setLive(false);
        s.setSource(LiveSource.NONE);
        s.setStreamUrl(null);
        s.setLiveSince(0L);
        s.resetOfflineStrikes();
        store().saveAsync();

        plugin.tagHook().apply(id, false);
        PluginConfig.Announcements a = cfg().announcements();
        if (a.endEnabled()) {
            plugin.text().broadcast(a.endMessage(),
                    plugin.text().streamerResolver(s.displayNameOrName(), s.channelUrl(), false));
        }
        Player online = Bukkit.getPlayer(id);
        if (online != null && reason == EndReason.STREAM_ENDED) {
            plugin.text().send(online, "auto-ended");
        }
        refreshOpenGuis();
        plugin.getLogger().info(s.displayNameOrName() + " is no longer live (" + reason.name().toLowerCase() + ").");
    }

    // ------------------------------------------------------------------ reminders

    private void startReminder(Streamer s) {
        UUID id = s.uuid();
        cancelReminder(id); // never spawn duplicates
        PluginConfig.Announcements a = cfg().announcements();
        if (!a.reminderEnabled()) {
            return;
        }
        long period = a.reminderPeriodTicks();
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            Streamer current = store().get(id);
            if (current == null || !current.isLive()) {
                cancelReminder(id);
                return;
            }
            String url = current.streamUrl() != null ? current.streamUrl() : current.channelUrl();
            TagResolver resolver = plugin.text().streamerResolver(current.displayNameOrName(), url, true);
            plugin.text().broadcast(cfg().announcements().reminderMessage(), resolver);
        }, period, period);
        reminderTasks.put(id, task);
    }

    private void cancelReminder(UUID id) {
        BukkitTask task = reminderTasks.remove(id);
        if (task != null) {
            task.cancel();
        }
    }

    /** Cancels every reminder and grace task (disable / reload). */
    public void cancelAllTasks() {
        reminderTasks.values().forEach(BukkitTask::cancel);
        reminderTasks.clear();
        graceTasks.values().forEach(BukkitTask::cancel);
        graceTasks.clear();
    }

    // ------------------------------------------------------------------ GUI helpers

    public void refreshOpenGuis() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            InventoryHolder holder = p.getOpenInventory().getTopInventory().getHolder(false);
            if (holder instanceof StreamsGui gui) {
                gui.render();
            }
        }
    }

    /** Closes all open streamer GUIs (used on disable so items can never be taken). */
    public void closeAllGuis() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            InventoryHolder holder = p.getOpenInventory().getTopInventory().getHolder(false);
            if (holder instanceof StreamsGui) {
                p.closeInventory();
            }
        }
    }
}
