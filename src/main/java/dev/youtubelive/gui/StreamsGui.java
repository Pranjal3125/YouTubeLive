package dev.youtubelive.gui;

import dev.youtubelive.YouTubeLivePlugin;
import dev.youtubelive.config.PluginConfig;
import dev.youtubelive.model.Streamer;
import dev.youtubelive.text.TextService;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Paginated streamer GUI. The holder identifies our inventory; all clicks/drags are cancelled in {@link GuiListener}.
 * Layout: all rows except the last show player heads; the bottom row holds navigation and info.
 */
public final class StreamsGui implements InventoryHolder {

    private static final Comparator<Streamer> ORDER = Comparator
            .comparing((Streamer s) -> !s.isLive())
            .thenComparing(s -> s.displayNameOrName().toLowerCase());

    private final YouTubeLivePlugin plugin;
    private final Inventory inventory;
    private final int size;
    private final int contentSlots;
    private final int prevSlot;
    private final int infoSlot;
    private final int nextSlot;
    private final Map<Integer, UUID> slotTargets = new HashMap<>();
    private int page;
    private int pages = 1;

    public StreamsGui(YouTubeLivePlugin plugin) {
        this.plugin = plugin;
        PluginConfig.Gui cfg = plugin.pluginConfig().gui();
        this.size = cfg.size();
        this.contentSlots = size - 9;
        this.prevSlot = size - 9 + 3;
        this.infoSlot = size - 9 + 4;
        this.nextSlot = size - 9 + 5;
        this.inventory = Bukkit.createInventory(this, size, plugin.text().render(cfg.title()));
        render();
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    public void open(Player player) {
        player.openInventory(inventory);
    }

    /** (Re)draws the current page. */
    public void render() {
        PluginConfig.Gui cfg = plugin.pluginConfig().gui();
        TextService text = plugin.text();
        List<Streamer> streamers = plugin.dataStore().all().stream().sorted(ORDER).toList();
        long liveCount = streamers.stream().filter(Streamer::isLive).count();

        pages = Math.max(1, (streamers.size() + contentSlots - 1) / contentSlots);
        page = Math.max(0, Math.min(page, pages - 1));

        slotTargets.clear();
        ItemStack filler = filler(cfg.fillerMaterial());
        for (int i = 0; i < size; i++) {
            inventory.setItem(i, filler);
        }

        int start = page * contentSlots;
        for (int i = 0; i < contentSlots && start + i < streamers.size(); i++) {
            Streamer s = streamers.get(start + i);
            inventory.setItem(i, head(s, cfg, text));
            slotTargets.put(i, s.uuid());
        }

        if (page > 0) {
            inventory.setItem(prevSlot, named(Material.ARROW, text, cfg.previousPage(), List.of()));
        }
        if (page < pages - 1) {
            inventory.setItem(nextSlot, named(Material.ARROW, text, cfg.nextPage(), List.of()));
        }
        TagResolver info = TagResolver.resolver(
                Placeholder.unparsed("live", String.valueOf(liveCount)),
                Placeholder.unparsed("total", String.valueOf(streamers.size())),
                Placeholder.unparsed("page", String.valueOf(page + 1)),
                Placeholder.unparsed("pages", String.valueOf(pages)));
        inventory.setItem(infoSlot, named(Material.BOOK, text, cfg.infoName(), cfg.infoLore(), info));
    }

    /** Handles a click on a raw slot of this (top) inventory. */
    public void handleClick(Player player, int rawSlot) {
        if (rawSlot == prevSlot && page > 0) {
            page--;
            render();
            return;
        }
        if (rawSlot == nextSlot && page < pages - 1) {
            page++;
            render();
            return;
        }
        UUID target = slotTargets.get(rawSlot);
        if (target == null) {
            return;
        }
        Streamer s = plugin.dataStore().get(target);
        if (s == null) {
            return;
        }
        // Close on the next tick (closing inside the click event is unsafe).
        Bukkit.getScheduler().runTask(plugin, () -> player.closeInventory());

        PluginConfig.Gui cfg = plugin.pluginConfig().gui();
        TextService text = plugin.text();
        String name = s.displayNameOrName();
        if (s.isLive() && s.streamUrl() != null) {
            player.sendMessage(text.render(cfg.clickMessageLive(), text.streamerResolver(name, s.streamUrl(), true)));
        } else if (s.channelUrl() != null) {
            player.sendMessage(text.render(cfg.clickMessageOffline(), text.streamerResolver(name, s.channelUrl(), false)));
        } else {
            text.send(player, "no-channel", Placeholder.unparsed("player", name));
        }
    }

    private ItemStack head(Streamer s, PluginConfig.Gui cfg, TextService text) {
        boolean live = s.isLive();
        boolean hasChannel = s.channelUrl() != null;
        TagResolver resolver = text.plainResolver(s.displayNameOrName(), s.currentUrl());
        List<String> lore = live ? cfg.liveLore() : (hasChannel ? cfg.offlineLore() : cfg.noChannelLore());

        ItemStack item = ItemStack.of(Material.PLAYER_HEAD);
        item.editMeta(SkullMeta.class, meta -> {
            meta.setOwningPlayer(Bukkit.getOfflinePlayer(s.uuid()));
            meta.displayName(text.item(live ? cfg.liveName() : cfg.offlineName(), resolver));
            meta.lore(text.itemLines(lore, resolver));
            if (live) {
                meta.setEnchantmentGlintOverride(true);
            }
        });
        return item;
    }

    private static ItemStack filler(Material material) {
        ItemStack item = ItemStack.of(material);
        item.editMeta(meta -> meta.setHideTooltip(true));
        return item;
    }

    private static ItemStack named(Material material, TextService text, String name, List<String> lore, TagResolver... resolvers) {
        ItemStack item = ItemStack.of(material);
        item.editMeta(meta -> {
            meta.displayName(text.item(name, resolvers));
            if (!lore.isEmpty()) {
                meta.lore(text.itemLines(lore, resolvers));
            }
        });
        return item;
    }
}
