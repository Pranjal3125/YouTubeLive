package dev.youtubelive.command;

import dev.youtubelive.YouTubeLivePlugin;
import dev.youtubelive.gui.StreamsGui;
import dev.youtubelive.live.LiveManager;
import dev.youtubelive.model.Streamer;
import dev.youtubelive.youtube.YouTubeUrls;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * /live setchannel &lt;url|@handle&gt; | /live &lt;display_name&gt; [stream_url] | /live off | /live gui | /live reload
 */
public final class LiveCommand implements TabExecutor {

    private static final String PERM_USE = "youtubelive.use";
    private static final String PERM_ADMIN = "youtubelive.admin";
    private static final int MAX_NAME_LENGTH = 32;

    private final YouTubeLivePlugin plugin;

    public LiveCommand(YouTubeLivePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            plugin.text().send(sender, "help");
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "help" -> plugin.text().send(sender, "help");
            case "gui" -> openGui(sender);
            case "reload" -> reload(sender);
            case "setchannel" -> setChannel(sender, args);
            case "off" -> off(sender);
            default -> manualLive(sender, args);
        }
        return true;
    }

    private void openGui(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            plugin.text().send(sender, "players-only");
            return;
        }
        new StreamsGui(plugin).open(player);
    }

    private void reload(CommandSender sender) {
        if (!sender.hasPermission(PERM_ADMIN)) {
            plugin.text().send(sender, "no-permission");
            return;
        }
        plugin.reloadAll();
        plugin.text().send(sender, "reloaded");
    }

    private void setChannel(CommandSender sender, String[] args) {
        Player player = requireUser(sender);
        if (player == null) {
            return;
        }
        if (args.length < 2) {
            plugin.text().send(player, "setchannel-usage");
            return;
        }
        Optional<String> channel = YouTubeUrls.parseChannel(String.join(" ", Arrays.copyOfRange(args, 1, args.length)));
        if (channel.isEmpty()) {
            plugin.text().send(player, "invalid-channel");
            return;
        }
        Streamer s = plugin.dataStore().getOrCreate(player.getUniqueId(), player.getName());
        s.setLastKnownName(player.getName());
        s.setChannelUrl(channel.get());
        s.clearSuppression();
        s.resetOfflineStrikes();
        plugin.dataStore().saveAsync();
        plugin.text().send(player, "channel-set",
                plugin.text().streamerResolver(s.displayNameOrName(), channel.get(), false));
        plugin.liveManager().refreshOpenGuis();
        plugin.poller().checkNow(player.getUniqueId());
    }

    private void off(CommandSender sender) {
        Player player = requireUser(sender);
        if (player == null) {
            return;
        }
        if (plugin.liveManager().stopByCommand(player)) {
            plugin.text().send(player, "live-off");
        } else {
            plugin.text().send(player, "not-live");
        }
    }

    private void manualLive(CommandSender sender, String[] args) {
        Player player = requireUser(sender);
        if (player == null) {
            return;
        }
        String explicitUrl = null;
        int nameEnd = args.length;
        String last = args[args.length - 1];
        if (YouTubeUrls.looksLikeUrl(last)) {
            Optional<String> normalized = YouTubeUrls.normalizeStreamUrl(last);
            if (normalized.isEmpty()) {
                plugin.text().send(player, "invalid-url");
                return;
            }
            explicitUrl = normalized.get();
            nameEnd--;
        }
        String displayName = String.join(" ", Arrays.copyOfRange(args, 0, nameEnd)).trim();
        if (displayName.isEmpty()) {
            displayName = player.getName();
        }
        if (displayName.length() > MAX_NAME_LENGTH) {
            plugin.text().send(player, "name-too-long");
            return;
        }
        LiveManager.ManualResult result = plugin.liveManager().startManual(player, displayName, explicitUrl);
        switch (result) {
            case NO_URL -> plugin.text().send(player, "no-url");
            case UPDATED -> plugin.text().send(player, "live-updated");
            case STARTED -> {
                Streamer s = plugin.dataStore().get(player.getUniqueId());
                String url = s == null ? null : s.streamUrl();
                plugin.text().send(player, "live-started", plugin.text().streamerResolver(displayName, url, true));
            }
        }
    }

    /** Returns the player if the sender is a player with youtubelive.use, otherwise sends an error and returns null. */
    private Player requireUser(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            plugin.text().send(sender, "players-only");
            return null;
        }
        if (!player.hasPermission(PERM_USE)) {
            plugin.text().send(player, "no-permission");
            return null;
        }
        return player;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> options = new ArrayList<>();
        if (args.length == 1) {
            options.add("gui");
            options.add("help");
            if (sender.hasPermission(PERM_USE)) {
                options.add("setchannel");
                options.add("off");
                if (sender instanceof Player p) {
                    options.add(p.getName());
                }
            }
            if (sender.hasPermission(PERM_ADMIN)) {
                options.add("reload");
            }
        } else if (args.length == 2 && args[0].equalsIgnoreCase("setchannel") && sender.hasPermission(PERM_USE)) {
            options.add("@");
            options.add("https://www.youtube.com/@");
            options.add("https://www.youtube.com/channel/");
        } else if (args.length >= 2 && sender.hasPermission(PERM_USE)
                && !List.of("setchannel", "off", "gui", "reload", "help").contains(args[0].toLowerCase(Locale.ROOT))) {
            options.add("https://www.youtube.com/watch?v=");
            options.add("https://youtu.be/");
        }
        String prefix = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
        return options.stream().filter(o -> o.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
    }
}
