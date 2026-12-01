package dev.youtubelive.command;

import dev.youtubelive.YouTubeLivePlugin;
import dev.youtubelive.gui.StreamsGui;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** /streams - opens the streamer GUI. No permission required. */
public final class StreamsCommand implements CommandExecutor {

    private final YouTubeLivePlugin plugin;

    public StreamsCommand(YouTubeLivePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            plugin.text().send(sender, "players-only");
            return true;
        }
        new StreamsGui(plugin).open(player);
        return true;
    }
}
