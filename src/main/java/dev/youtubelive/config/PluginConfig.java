package dev.youtubelive.config;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import org.bukkit.Material;
import org.bukkit.configuration.Configuration;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Immutable, validated snapshot of config.yml. Re-created on every reload.
 * Missing keys automatically fall back to the defaults bundled inside the jar.
 */
public record PluginConfig(
        String prefix,
        String tagText,
        TagFormat tagFormat,
        Detection detection,
        boolean autoOffOnQuitManual,
        int manualGraceSeconds,
        int offSuppressCooldownMinutes,
        Announcements announcements,
        ChatLink chatLink,
        Gui gui,
        LuckPermsSettings luckPerms,
        Map<String, List<String>> messages
) {

    public enum TagFormat { LEGACY_AMPERSAND, LEGACY_SECTION, MINIMESSAGE, PLAIN }

    public record Detection(boolean enabled, int checkIntervalSeconds, int requestTimeoutSeconds,
                            int maxConcurrentRequests, int offlineConfirmations, String userAgent,
                            String acceptLanguage, String consentCookie, boolean debug) {
    }

    public record Announcements(boolean startEnabled, List<String> startMessage,
                                boolean soundEnabled, Sound sound,
                                boolean reminderEnabled, int reminderIntervalMinutes, List<String> reminderMessage,
                                boolean endEnabled, List<String> endMessage) {

        /** Reminder period in server ticks (minutes * 60 * 20). */
        public long reminderPeriodTicks() {
            return reminderIntervalMinutes * 60L * 20L;
        }
    }

    public record ChatLink(String liveText, String liveHover, String channelText, String channelHover, String urlStyle) {
    }

    public record Gui(String title, int size, Material fillerMaterial,
                      String liveName, List<String> liveLore,
                      String offlineName, List<String> offlineLore, List<String> noChannelLore,
                      String previousPage, String nextPage, String infoName, List<String> infoLore,
                      String clickMessageLive, String clickMessageOffline) {
    }

    public record LuckPermsSettings(boolean enabled, Mode mode, String group, boolean createGroupIfMissing,
                                    String groupPrefix, int groupPrefixPriority,
                                    String groupSuffix, int groupSuffixPriority,
                                    String prefix, int prefixPriority,
                                    String suffix, int suffixPriority) {
        public enum Mode { GROUP, META_PREFIX, META_SUFFIX }
    }

    public static PluginConfig load(FileConfiguration c, Logger log) {
        TagFormat tagFormat = parseEnum(TagFormat.class, c.getString("tag.placeholder-format"), TagFormat.LEGACY_AMPERSAND,
                "tag.placeholder-format", log);

        Detection detection = new Detection(
                c.getBoolean("detection.enabled", true),
                clamp(c.getInt("check-interval-seconds", 60), 15, 3600, "check-interval-seconds", log),
                clamp(c.getInt("detection.request-timeout-seconds", 15), 3, 120, "detection.request-timeout-seconds", log),
                clamp(c.getInt("detection.max-concurrent-requests", 3), 1, 16, "detection.max-concurrent-requests", log),
                clamp(c.getInt("detection.offline-confirmations", 2), 1, 20, "detection.offline-confirmations", log),
                str(c, "detection.user-agent"),
                str(c, "detection.accept-language"),
                str(c, "detection.consent-cookie"),
                c.getBoolean("detection.debug", false));

        Sound sound = null;
        boolean soundEnabled = c.getBoolean("announcements.sound.enabled", true);
        String soundName = str(c, "announcements.sound.name");
        if (soundEnabled && !soundName.isBlank()) {
            try {
                @SuppressWarnings("PatternValidation")
                Key key = Key.key(soundName.toLowerCase(Locale.ROOT));
                sound = Sound.sound(key, Sound.Source.MASTER,
                        (float) c.getDouble("announcements.sound.volume", 1.0),
                        (float) c.getDouble("announcements.sound.pitch", 1.0));
            } catch (Exception e) {
                log.warning("Invalid announcements.sound.name '" + soundName + "' - sound disabled.");
                soundEnabled = false;
            }
        }

        Announcements announcements = new Announcements(
                c.getBoolean("announcements.start-enabled", true),
                lines(c, "announcements.start-message"),
                soundEnabled && sound != null,
                sound,
                c.getBoolean("announcements.reminder-enabled", true),
                clamp(c.getInt("announcements.reminder-interval-minutes", 25), 1, 1440,
                        "announcements.reminder-interval-minutes", log),
                lines(c, "announcements.reminder-message"),
                c.getBoolean("announcements.end-enabled", false),
                lines(c, "announcements.end-message"));

        ChatLink chatLink = new ChatLink(
                str(c, "chat-link.live-text"),
                str(c, "chat-link.live-hover"),
                str(c, "chat-link.channel-text"),
                str(c, "chat-link.channel-hover"),
                str(c, "chat-link.url-style"));

        int size = c.getInt("gui.size", 54);
        int fixedSize = Math.max(18, Math.min(54, (size / 9) * 9));
        if (fixedSize != size) {
            log.warning("gui.size must be 18, 27, 36, 45 or 54 - using " + fixedSize + ".");
        }
        Material filler = Material.matchMaterial(str(c, "gui.filler-material"));
        if (filler == null || !filler.isItem() || filler.isAir()) {
            log.warning("Invalid gui.filler-material - using GRAY_STAINED_GLASS_PANE.");
            filler = Material.GRAY_STAINED_GLASS_PANE;
        }
        Gui gui = new Gui(
                str(c, "gui.title"), fixedSize, filler,
                str(c, "gui.live-name"), lines(c, "gui.live-lore"),
                str(c, "gui.offline-name"), lines(c, "gui.offline-lore"), lines(c, "gui.no-channel-lore"),
                str(c, "gui.previous-page"), str(c, "gui.next-page"),
                str(c, "gui.info-name"), lines(c, "gui.info-lore"),
                str(c, "gui.click-message-live"), str(c, "gui.click-message-offline"));

        String modeRaw = str(c, "luckperms.mode").trim().toUpperCase(Locale.ROOT).replace('-', '_');
        LuckPermsSettings.Mode mode = parseEnum(LuckPermsSettings.Mode.class, modeRaw, LuckPermsSettings.Mode.GROUP,
                "luckperms.mode", log);
        String group = str(c, "luckperms.group").trim().toLowerCase(Locale.ROOT);
        if (group.isEmpty()) {
            group = "yt-live";
        }
        LuckPermsSettings lp = new LuckPermsSettings(
                c.getBoolean("luckperms.enabled", true), mode, group,
                c.getBoolean("luckperms.create-group-if-missing", true),
                str(c, "luckperms.group-prefix"), c.getInt("luckperms.group-prefix-priority", 1000),
                str(c, "luckperms.group-suffix"), c.getInt("luckperms.group-suffix-priority", 1000),
                str(c, "luckperms.prefix"), c.getInt("luckperms.prefix-priority", 1000),
                str(c, "luckperms.suffix"), c.getInt("luckperms.suffix-priority", 1000));

        return new PluginConfig(
                str(c, "prefix"),
                str(c, "tag.text"),
                tagFormat,
                detection,
                c.getBoolean("auto-off-on-quit-manual", true),
                Math.max(0, c.getInt("manual-mode-quit-grace-period-seconds", 300)),
                Math.max(0, c.getInt("off-command.suppress-cooldown-minutes", 0)),
                announcements, chatLink, gui, lp,
                loadMessages(c));
    }

    /** Returns the message lines for a key (empty list if not configured). */
    public List<String> message(String key) {
        return messages.getOrDefault(key, List.of());
    }

    private static Map<String, List<String>> loadMessages(FileConfiguration c) {
        Set<String> keys = new LinkedHashSet<>();
        ConfigurationSection own = c.getConfigurationSection("messages");
        if (own != null) {
            keys.addAll(own.getKeys(false));
        }
        Configuration defaults = c.getDefaults();
        if (defaults != null) {
            ConfigurationSection def = defaults.getConfigurationSection("messages");
            if (def != null) {
                keys.addAll(def.getKeys(false));
            }
        }
        Map<String, List<String>> map = new HashMap<>();
        for (String key : keys) {
            map.put(key, lines(c, "messages." + key));
        }
        return Collections.unmodifiableMap(map);
    }

    private static String str(FileConfiguration c, String path) {
        String value = c.getString(path);
        return value == null ? "" : value;
    }

    /** Accepts either a YAML list or a single string. */
    private static List<String> lines(FileConfiguration c, String path) {
        if (c.isList(path)) {
            return List.copyOf(c.getStringList(path));
        }
        String single = c.getString(path);
        return single == null ? List.of() : List.of(single);
    }

    private static int clamp(int value, int min, int max, String path, Logger log) {
        if (value < min || value > max) {
            int fixed = Math.max(min, Math.min(max, value));
            log.warning(path + " must be between " + min + " and " + max + " - using " + fixed + ".");
            return fixed;
        }
        return value;
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> type, String raw, E fallback, String path, Logger log) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Enum.valueOf(type, raw.trim().toUpperCase(Locale.ROOT).replace('-', '_'));
        } catch (IllegalArgumentException e) {
            log.warning("Invalid value '" + raw + "' for " + path + " - using " + fallback.name() + ".");
            return fallback;
        }
    }
}
