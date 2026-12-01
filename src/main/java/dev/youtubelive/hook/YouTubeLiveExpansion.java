package dev.youtubelive.hook;

import dev.youtubelive.YouTubeLivePlugin;
import dev.youtubelive.model.Streamer;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;

import java.util.Locale;

/**
 * PlaceholderAPI expansion:
 * <ul>
 *     <li>%youtubelive_tag%    - formatted [LIVE on YouTube] tag while live, "" when offline</li>
 *     <li>%youtubelive_status% - LIVE / OFFLINE</li>
 *     <li>%youtubelive_url%    - stream URL when live, channel URL when offline ("" if none)</li>
 *     <li>%youtubelive_name%   - streamer display name</li>
 *     <li>%youtubelive_is_live% - true / false</li>
 *     <li>%youtubelive_live_count% - number of streamers live right now</li>
 * </ul>
 * Thread-safe (TAB may request placeholders asynchronously). Only loaded when PlaceholderAPI is installed.
 */
public final class YouTubeLiveExpansion extends PlaceholderExpansion {

    private final YouTubeLivePlugin plugin;

    private YouTubeLiveExpansion(YouTubeLivePlugin plugin) {
        this.plugin = plugin;
    }

    /** Registers the expansion and returns an action that unregisters it. */
    public static Runnable registerExpansion(YouTubeLivePlugin plugin) {
        YouTubeLiveExpansion expansion = new YouTubeLiveExpansion(plugin);
        if (!expansion.register()) {
            throw new IllegalStateException("PlaceholderAPI refused to register the 'youtubelive' expansion");
        }
        return expansion::unregister;
    }

    @Override
    public String getIdentifier() {
        return "youtubelive";
    }

    @Override
    public String getAuthor() {
        return String.join(", ", plugin.getPluginMeta().getAuthors());
    }

    @Override
    public String getVersion() {
        return plugin.getPluginMeta().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public boolean canRegister() {
        return true;
    }

    @Override
    public String onRequest(OfflinePlayer player, String params) {
        String key = params.toLowerCase(Locale.ROOT);
        if (key.equals("live_count")) {
            return String.valueOf(plugin.dataStore().liveCount());
        }
        Streamer s = player == null ? null : plugin.dataStore().get(player.getUniqueId());
        boolean live = s != null && s.isLive();
        return switch (key) {
            case "tag" -> live ? plugin.text().tagForPlaceholder() : "";
            case "status" -> live ? "LIVE" : "OFFLINE";
            case "is_live" -> String.valueOf(live);
            case "url" -> {
                String url = s == null ? null : s.currentUrl();
                yield url == null ? "" : url;
            }
            case "name" -> s == null ? (player == null || player.getName() == null ? "" : player.getName())
                    : s.displayNameOrName();
            default -> null;
        };
    }
}
