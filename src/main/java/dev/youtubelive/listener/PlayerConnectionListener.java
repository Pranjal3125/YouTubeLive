package dev.youtubelive.listener;

import dev.youtubelive.YouTubeLivePlugin;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/** Reconnect safety: manual-mode grace periods; auto-detected streams ignore disconnects. */
public final class PlayerConnectionListener implements Listener {

    private final YouTubeLivePlugin plugin;

    public PlayerConnectionListener(YouTubeLivePlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        plugin.liveManager().handleJoin(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        plugin.liveManager().handleQuit(event.getPlayer());
    }
}
