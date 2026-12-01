package dev.youtubelive.hook;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Applies / removes the permission-plugin side of the live tag (LuckPerms group or prefix). */
public interface LiveTagHook {

    /**
     * Ensures the user has (live = true) or does not have (live = false) the live tag.
     * Works for offline users too. Never throws; the future always completes normally.
     */
    CompletableFuture<Void> apply(UUID uuid, boolean live);

    String describe();
}
