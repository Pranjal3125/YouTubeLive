package dev.youtubelive;

import dev.youtubelive.command.LiveCommand;
import dev.youtubelive.command.StreamsCommand;
import dev.youtubelive.config.PluginConfig;
import dev.youtubelive.gui.GuiListener;
import dev.youtubelive.hook.LiveTagHook;
import dev.youtubelive.hook.LuckPermsTagHook;
import dev.youtubelive.hook.NoopTagHook;
import dev.youtubelive.hook.YouTubeLiveExpansion;
import dev.youtubelive.listener.PlayerConnectionListener;
import dev.youtubelive.live.LiveManager;
import dev.youtubelive.live.LivePoller;
import dev.youtubelive.storage.DataStore;
import dev.youtubelive.text.TextService;
import dev.youtubelive.youtube.YouTubeLiveChecker;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Objects;
import java.util.logging.Level;

/**
 * YouTubeLive main class. Pure Paper + Adventure API (no NMS / CraftBukkit) so the same jar runs on
 * Paper 26.2 and Paper 26.3.
 */
public final class YouTubeLivePlugin extends JavaPlugin {

    private PluginConfig pluginConfig;
    private TextService text;
    private DataStore dataStore;
    private LiveTagHook tagHook = NoopTagHook.INSTANCE;
    private YouTubeLiveChecker checker;
    private LivePoller poller;
    private LiveManager liveManager;
    private Runnable placeholderUnregister;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        reloadConfig();
        this.pluginConfig = PluginConfig.load(getConfig(), getLogger());
        this.text = new TextService(this);

        this.dataStore = new DataStore(this);
        this.dataStore.load();

        this.tagHook = createTagHook(pluginConfig);
        this.checker = new YouTubeLiveChecker(this);
        this.liveManager = new LiveManager(this);

        Bukkit.getPluginManager().registerEvents(new PlayerConnectionListener(this), this);
        Bukkit.getPluginManager().registerEvents(new GuiListener(), this);

        LiveCommand liveCommand = new LiveCommand(this);
        PluginCommand live = Objects.requireNonNull(getCommand("live"), "command 'live' missing from plugin.yml");
        live.setExecutor(liveCommand);
        live.setTabCompleter(liveCommand);
        PluginCommand streams = Objects.requireNonNull(getCommand("streams"), "command 'streams' missing from plugin.yml");
        streams.setExecutor(new StreamsCommand(this));

        liveManager.restoreState(null);

        this.poller = new LivePoller(this);
        poller.start();

        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            try {
                this.placeholderUnregister = YouTubeLiveExpansion.registerExpansion(this);
                getLogger().info("Hooked into PlaceholderAPI (%youtubelive_tag%, %youtubelive_status%, %youtubelive_url%).");
            } catch (Throwable t) {
                getLogger().log(Level.WARNING, "Failed to register PlaceholderAPI expansion", t);
            }
        }

        getLogger().info("YouTubeLive enabled - " + dataStore.all().size() + " streamer(s) loaded, "
                + "tag hook: " + tagHook.describe() + ".");
    }

    @Override
    public void onDisable() {
        if (poller != null) {
            poller.stop();
        }
        if (liveManager != null) {
            liveManager.closeAllGuis();
            liveManager.cancelAllTasks();
        }
        if (placeholderUnregister != null) {
            try {
                placeholderUnregister.run();
            } catch (Throwable ignored) {
                // PlaceholderAPI may already be disabled
            }
            placeholderUnregister = null;
        }
        if (checker != null) {
            checker.close();
        }
        if (dataStore != null) {
            dataStore.shutdown();
        }
        tagHook = NoopTagHook.INSTANCE;
    }

    /**
     * Reloads config.yml and data.yml without duplicating timers. Must be called on the main thread.
     */
    public void reloadAll() {
        poller.stop();
        liveManager.cancelAllTasks();
        dataStore.awaitPendingWrites();

        PluginConfig oldConfig = this.pluginConfig;
        reloadConfig();
        this.pluginConfig = PluginConfig.load(getConfig(), getLogger());

        LiveTagHook previousHook = null;
        if (!Objects.equals(oldConfig.luckPerms(), pluginConfig.luckPerms())) {
            previousHook = this.tagHook;
            this.tagHook = createTagHook(pluginConfig);
        }

        dataStore.load();
        liveManager.restoreState(previousHook);
        liveManager.refreshOpenGuis();

        this.poller = new LivePoller(this);
        poller.start();
        getLogger().info("Reloaded: " + dataStore.all().size() + " streamer(s), tag hook: " + tagHook.describe() + ".");
    }

    private LiveTagHook createTagHook(PluginConfig config) {
        if (!config.luckPerms().enabled()) {
            return NoopTagHook.INSTANCE;
        }
        if (!Bukkit.getPluginManager().isPluginEnabled("LuckPerms")) {
            getLogger().info("LuckPerms not found - LuckPerms tag integration disabled (PlaceholderAPI/TAB still works).");
            return NoopTagHook.INSTANCE;
        }
        try {
            return LuckPermsTagHook.create(this, config.luckPerms());
        } catch (Throwable t) {
            getLogger().log(Level.WARNING, "Failed to hook into LuckPerms", t);
            return NoopTagHook.INSTANCE;
        }
    }

    public PluginConfig pluginConfig() {
        return pluginConfig;
    }

    public TextService text() {
        return text;
    }

    public DataStore dataStore() {
        return dataStore;
    }

    public LiveTagHook tagHook() {
        return tagHook;
    }

    public YouTubeLiveChecker checker() {
        return checker;
    }

    public LivePoller poller() {
        return poller;
    }

    public LiveManager liveManager() {
        return liveManager;
    }
}
