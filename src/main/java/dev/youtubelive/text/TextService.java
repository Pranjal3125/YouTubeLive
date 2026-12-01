package dev.youtubelive.text;

import dev.youtubelive.YouTubeLivePlugin;
import dev.youtubelive.config.PluginConfig;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;

import java.util.ArrayList;
import java.util.List;

/**
 * All MiniMessage / Adventure rendering. User-controlled values (display names, URLs) are always inserted with
 * {@link Placeholder#unparsed} or as pre-built components, so players can never inject MiniMessage tags.
 */
public final class TextService {

    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final LegacyComponentSerializer LEGACY_AMPERSAND = LegacyComponentSerializer.builder()
            .character('&').hexColors().build();
    private static final LegacyComponentSerializer LEGACY_SECTION = LegacyComponentSerializer.builder()
            .character(LegacyComponentSerializer.SECTION_CHAR).hexColors().useUnusualXRepeatedCharacterHexFormat().build();

    private record CachedTag(PluginConfig config, String value) {
    }

    private final YouTubeLivePlugin plugin;
    private volatile CachedTag cachedTag;

    public TextService(YouTubeLivePlugin plugin) {
        this.plugin = plugin;
    }

    private PluginConfig cfg() {
        return plugin.pluginConfig();
    }

    /** Global placeholders: &lt;prefix&gt; and &lt;tag&gt;. */
    public TagResolver base() {
        PluginConfig c = cfg();
        return TagResolver.resolver(
                Placeholder.parsed("prefix", c.prefix()),
                Placeholder.parsed("tag", c.tagText()));
    }

    public Component render(String template, TagResolver... extra) {
        if (template == null || template.isEmpty()) {
            return Component.empty();
        }
        return MM.deserialize(template, TagResolver.resolver(base(), TagResolver.resolver(extra)));
    }

    /** Renders text for item names/lore (italic disabled unless explicitly set). */
    public Component item(String template, TagResolver... extra) {
        return render(template, extra).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    public List<Component> itemLines(List<String> templates, TagResolver... extra) {
        List<Component> out = new ArrayList<>(templates.size());
        for (String line : templates) {
            out.add(item(line, extra));
        }
        return out;
    }

    /** Sends a configured message (all lines) from the messages section. */
    public void send(Audience audience, String key, TagResolver... extra) {
        for (String line : cfg().message(key)) {
            audience.sendMessage(render(line, extra));
        }
    }

    /** Broadcasts lines to every online player and the console. */
    public void broadcast(List<String> lines, TagResolver... extra) {
        for (String line : lines) {
            Bukkit.getServer().sendMessage(render(line, extra));
        }
    }

    /**
     * Placeholders for a streamer: &lt;player&gt; (plain text), &lt;url&gt; (clickable URL text) and &lt;link&gt;
     * (clickable button built with ClickEvent.openUrl + HoverEvent.showText).
     */
    public TagResolver streamerResolver(String displayName, String url, boolean live) {
        String safeUrl = url == null ? "" : url;
        return TagResolver.resolver(
                Placeholder.unparsed("player", displayName),
                Placeholder.component("url", urlComponent(displayName, safeUrl, live)),
                Placeholder.component("link", link(displayName, safeUrl, live)));
    }

    /** Plain placeholders for item names/lore (no click events, which do nothing in items). */
    public TagResolver plainResolver(String displayName, String url) {
        return TagResolver.resolver(
                Placeholder.unparsed("player", displayName),
                Placeholder.unparsed("url", url == null ? "" : url));
    }

    /** The clickable [▶ Watch Live] / [▶ Visit Channel] button. */
    public Component link(String displayName, String url, boolean live) {
        if (url == null || url.isBlank()) {
            return Component.empty();
        }
        PluginConfig.ChatLink cl = cfg().chatLink();
        Component label = render(live ? cl.liveText() : cl.channelText(), plainResolver(displayName, url));
        return label
                .clickEvent(ClickEvent.openUrl(url))
                .hoverEvent(HoverEvent.showText(hover(displayName, url, live)));
    }

    /** The URL itself as clickable text. */
    public Component urlComponent(String displayName, String url, boolean live) {
        if (url == null || url.isBlank()) {
            return Component.empty();
        }
        Component text = MM.deserialize(cfg().chatLink().urlStyle() + "<raw_url>", Placeholder.unparsed("raw_url", url));
        return text
                .clickEvent(ClickEvent.openUrl(url))
                .hoverEvent(HoverEvent.showText(hover(displayName, url, live)));
    }

    private Component hover(String displayName, String url, boolean live) {
        PluginConfig.ChatLink cl = cfg().chatLink();
        return render(live ? cl.liveHover() : cl.channelHover(), plainResolver(displayName, url));
    }

    /** The live tag serialized for PlaceholderAPI (cached per config instance, thread-safe). */
    public String tagForPlaceholder() {
        PluginConfig c = cfg();
        CachedTag cached = this.cachedTag;
        if (cached != null && cached.config() == c) {
            return cached.value();
        }
        String value = switch (c.tagFormat()) {
            case MINIMESSAGE -> c.tagText();
            case PLAIN -> PlainTextComponentSerializer.plainText().serialize(MM.deserialize(c.tagText()));
            case LEGACY_SECTION -> LEGACY_SECTION.serialize(MM.deserialize(c.tagText()));
            case LEGACY_AMPERSAND -> LEGACY_AMPERSAND.serialize(MM.deserialize(c.tagText()));
        };
        this.cachedTag = new CachedTag(c, value);
        return value;
    }
}
