package dev.youtubelive.storage;

import dev.youtubelive.YouTubeLivePlugin;
import dev.youtubelive.model.LiveSource;
import dev.youtubelive.model.Streamer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

/**
 * Persistent data.yml storage. Serialization happens on the main thread, disk writes happen on a dedicated
 * single IO thread (ordered, atomic temp-file + move) so the server tick is never blocked by disk IO.
 */
public final class DataStore {

    private final YouTubeLivePlugin plugin;
    private final Path file;
    private final Map<UUID, Streamer> streamers = new ConcurrentHashMap<>();
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "YouTubeLive-IO");
        t.setDaemon(true);
        return t;
    });
    private final Object writeLock = new Object();

    public DataStore(YouTubeLivePlugin plugin) {
        this.plugin = plugin;
        this.file = plugin.getDataFolder().toPath().resolve("data.yml");
    }

    public void load() {
        streamers.clear();
        if (!Files.exists(file)) {
            return;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file.toFile());
        ConfigurationSection root = yaml.getConfigurationSection("streamers");
        if (root == null) {
            return;
        }
        for (String key : root.getKeys(false)) {
            UUID uuid;
            try {
                uuid = UUID.fromString(key);
            } catch (IllegalArgumentException e) {
                plugin.getLogger().warning("Skipping invalid UUID in data.yml: " + key);
                continue;
            }
            ConfigurationSection sec = root.getConfigurationSection(key);
            if (sec == null) {
                continue;
            }
            Streamer s = new Streamer(uuid);
            s.setLastKnownName(blankToNull(sec.getString("name")));
            s.setDisplayName(blankToNull(sec.getString("display-name")));
            s.setChannelUrl(blankToNull(sec.getString("channel")));

            boolean live = sec.getBoolean("live", false);
            String streamUrl = blankToNull(sec.getString("stream-url"));
            if (live && streamUrl != null) {
                LiveSource source = parseSource(sec.getString("source"), sec.getBoolean("manual-override", false));
                s.setLive(true);
                s.setSource(source);
                s.setStreamUrl(streamUrl);
                s.setLiveSince(sec.getLong("live-since", System.currentTimeMillis()));
            }
            s.setSuppressedVideoId(blankToNull(sec.getString("suppressed-video-id")));
            s.setSuppressedUntil(sec.getLong("suppressed-until", 0L));
            streamers.put(uuid, s);
        }
    }

    public Streamer get(UUID uuid) {
        return streamers.get(uuid);
    }

    public Streamer getOrCreate(UUID uuid, String playerName) {
        return streamers.computeIfAbsent(uuid, id -> {
            Streamer s = new Streamer(id);
            s.setLastKnownName(playerName);
            s.setDisplayName(playerName);
            return s;
        });
    }

    /** Snapshot copy - safe to iterate while modifying state. */
    public List<Streamer> all() {
        return List.copyOf(streamers.values());
    }

    public long liveCount() {
        return streamers.values().stream().filter(Streamer::isLive).count();
    }

    /** Serializes now (call on main thread) and writes asynchronously. */
    public void saveAsync() {
        String data = serialize();
        if (io.isShutdown()) {
            write(data);
            return;
        }
        try {
            io.execute(() -> write(data));
        } catch (Exception e) {
            write(data);
        }
    }

    /** Blocks until all queued writes are flushed (max 5 seconds). */
    public void awaitPendingWrites() {
        if (io.isShutdown()) {
            return;
        }
        try {
            io.submit(() -> { }).get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            plugin.getLogger().log(Level.WARNING, "Timed out waiting for data.yml writes", e);
        }
    }

    /** Flushes queued writes, stops the IO thread and performs a final synchronous save. */
    public void shutdown() {
        io.shutdown();
        try {
            if (!io.awaitTermination(5, TimeUnit.SECONDS)) {
                io.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        write(serialize());
    }

    private String serialize() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().setHeader(List.of(
                "YouTubeLive data - managed by the plugin.",
                "Edit only while the server is stopped, or run /live reload afterwards."));
        List<Streamer> sorted = all().stream()
                .sorted(Comparator.comparing(s -> s.uuid().toString()))
                .toList();
        yaml.createSection("streamers");
        for (Streamer s : sorted) {
            String base = "streamers." + s.uuid();
            yaml.set(base + ".name", s.lastKnownName());
            yaml.set(base + ".display-name", s.displayName());
            yaml.set(base + ".channel", s.channelUrl());
            yaml.set(base + ".live", s.isLive());
            yaml.set(base + ".source", s.source().name());
            yaml.set(base + ".manual-override", s.isManualOverride());
            yaml.set(base + ".stream-url", s.isLive() ? s.streamUrl() : null);
            yaml.set(base + ".live-since", s.isLive() ? s.liveSince() : 0L);
            yaml.set(base + ".suppressed-video-id", s.suppressedVideoId());
            yaml.set(base + ".suppressed-until", s.suppressedUntil());
        }
        return yaml.saveToString();
    }

    private void write(String data) {
        synchronized (writeLock) {
            try {
                Files.createDirectories(file.getParent());
                Path tmp = file.resolveSibling("data.yml.tmp");
                Files.writeString(tmp, data, StandardCharsets.UTF_8);
                try {
                    Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException e) {
                plugin.getLogger().log(Level.SEVERE, "Could not save data.yml", e);
            }
        }
    }

    private static LiveSource parseSource(String raw, boolean manualOverride) {
        if (raw != null) {
            try {
                LiveSource src = LiveSource.valueOf(raw.trim().toUpperCase(Locale.ROOT));
                if (src != LiveSource.NONE) {
                    return src;
                }
            } catch (IllegalArgumentException ignored) {
                // fall through
            }
        }
        return manualOverride ? LiveSource.MANUAL : LiveSource.AUTO;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
