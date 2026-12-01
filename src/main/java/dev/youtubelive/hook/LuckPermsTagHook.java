package dev.youtubelive.hook;

import dev.youtubelive.YouTubeLivePlugin;
import dev.youtubelive.config.PluginConfig.LuckPermsSettings;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.model.group.GroupManager;
import net.luckperms.api.model.user.User;
import net.luckperms.api.node.NodeType;
import net.luckperms.api.node.types.InheritanceNode;
import net.luckperms.api.node.types.PrefixNode;
import net.luckperms.api.node.types.SuffixNode;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * LuckPerms integration. Only adds/removes ONE node (an inheritance node for the live group, or one prefix node),
 * so existing ranks, primary groups and prefixes are never overwritten.
 * Uses {@code UserManager#modifyUser} which loads, edits and saves the user - works for offline users too.
 * Operations for the same user are queued so they can never race each other.
 *
 * <p>This class is only loaded when LuckPerms is installed (soft dependency).</p>
 */
public final class LuckPermsTagHook implements LiveTagHook {

    private final YouTubeLivePlugin plugin;
    private final LuckPerms api;
    private final LuckPermsSettings settings;
    private final CompletableFuture<Void> ready;
    private final ConcurrentHashMap<UUID, CompletableFuture<Void>> queues = new ConcurrentHashMap<>();

    private LuckPermsTagHook(YouTubeLivePlugin plugin, LuckPerms api, LuckPermsSettings settings) {
        this.plugin = plugin;
        this.api = api;
        this.settings = settings;
        this.ready = settings.mode() == LuckPermsSettings.Mode.GROUP ? prepareGroup() : CompletableFuture.completedFuture(null);
    }

    public static LiveTagHook create(YouTubeLivePlugin plugin, LuckPermsSettings settings) {
        LuckPermsTagHook hook = new LuckPermsTagHook(plugin, LuckPermsProvider.get(), settings);
        plugin.getLogger().info("Hooked into LuckPerms (mode: " + settings.mode().name().toLowerCase().replace('_', '-')
                + (settings.mode() == LuckPermsSettings.Mode.GROUP ? ", group: " + settings.group() : "") + ").");
        return hook;
    }

    private CompletableFuture<Void> prepareGroup() {
        GroupManager groups = api.getGroupManager();
        return groups.loadGroup(settings.group()).thenCompose(existing -> {
            if (existing.isPresent()) {
                return CompletableFuture.<Void>completedFuture(null);
            }
            if (!settings.createGroupIfMissing()) {
                plugin.getLogger().warning("LuckPerms group '" + settings.group() + "' does not exist. Create it with: "
                        + "/lp creategroup " + settings.group());
                return CompletableFuture.<Void>completedFuture(null);
            }
            return groups.createAndLoadGroup(settings.group()).thenCompose(group -> {
                if (!settings.groupPrefix().isBlank() && group.getNodes(NodeType.PREFIX).isEmpty()) {
                    group.data().add(PrefixNode.builder(settings.groupPrefix(), settings.groupPrefixPriority()).build());
                }
                if (!settings.groupSuffix().isBlank() && group.getNodes(NodeType.SUFFIX).isEmpty()) {
                    group.data().add(SuffixNode.builder(settings.groupSuffix(), settings.groupSuffixPriority()).build());
                }
                return groups.saveGroup(group).thenRun(() ->
                        plugin.getLogger().info("Created LuckPerms group '" + settings.group() + "'."));
            });
        }).exceptionally(ex -> {
            plugin.getLogger().log(Level.WARNING, "Could not prepare LuckPerms group '" + settings.group() + "'", ex);
            return null;
        });
    }

    @Override
    public CompletableFuture<Void> apply(UUID uuid, boolean live) {
        CompletableFuture<Void> next = queues.compute(uuid, (id, previous) -> {
            CompletableFuture<Void> base = previous == null ? ready : previous;
            return base
                    .handle((v, ex) -> (Void) null)
                    .thenCompose(v -> modify(id, live))
                    .exceptionally(ex -> {
                        plugin.getLogger().log(Level.WARNING, "LuckPerms update failed for " + id, ex);
                        return null;
                    });
        });
        next.whenComplete((v, ex) -> queues.remove(uuid, next));
        return next;
    }

    private CompletableFuture<Void> modify(UUID uuid, boolean live) {
        return api.getUserManager().modifyUser(uuid, user -> {
            switch (settings.mode()) {
                case GROUP -> applyGroup(user, live);
                case META_PREFIX -> applyPrefix(user, live);
                case META_SUFFIX -> applySuffix(user, live);
            }
        });
    }

    private void applyGroup(User user, boolean live) {
        String group = settings.group();
        boolean has = user.getNodes(NodeType.INHERITANCE).stream()
                .anyMatch(n -> n.getGroupName().equalsIgnoreCase(group) && n.getContexts().isEmpty() && !n.hasExpiry());
        if (live && !has) {
            user.data().add(InheritanceNode.builder(group).build());
        } else if (!live) {
            user.data().clear(NodeType.INHERITANCE.predicate(n -> n.getGroupName().equalsIgnoreCase(group)));
        }
    }

    private void applyPrefix(User user, boolean live) {
        String prefix = settings.prefix();
        int priority = settings.prefixPriority();
        boolean has = user.getNodes(NodeType.PREFIX).stream()
                .anyMatch(n -> n.getPriority() == priority && n.getMetaValue().equals(prefix) && n.getContexts().isEmpty());
        if (live && !has) {
            user.data().add(PrefixNode.builder(prefix, priority).build());
        } else if (!live) {
            user.data().clear(NodeType.PREFIX.predicate(n -> n.getPriority() == priority && n.getMetaValue().equals(prefix)));
        }
    }

    private void applySuffix(User user, boolean live) {
        String suffix = settings.suffix();
        int priority = settings.suffixPriority();
        boolean has = user.getNodes(NodeType.SUFFIX).stream()
                .anyMatch(n -> n.getPriority() == priority && n.getMetaValue().equals(suffix) && n.getContexts().isEmpty());
        if (live && !has) {
            user.data().add(SuffixNode.builder(suffix, priority).build());
        } else if (!live) {
            user.data().clear(NodeType.SUFFIX.predicate(n -> n.getPriority() == priority && n.getMetaValue().equals(suffix)));
        }
    }

    @Override
    public String describe() {
        return "LuckPerms/" + settings.mode().name().toLowerCase().replace('_', '-');
    }
}
