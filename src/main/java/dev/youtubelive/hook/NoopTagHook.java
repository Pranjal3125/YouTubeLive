package dev.youtubelive.hook;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Used when LuckPerms is absent or disabled in config. */
public final class NoopTagHook implements LiveTagHook {

    public static final NoopTagHook INSTANCE = new NoopTagHook();

    private NoopTagHook() {
    }

    @Override
    public CompletableFuture<Void> apply(UUID uuid, boolean live) {
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public String describe() {
        return "none";
    }
}
