package net.skstudios.rtp.lib.platform;

import net.skstudios.rtp.RtpPlugin;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Teleport helper. Drop-in replacement of the original (same public methods).
 * New: before the player is moved, the chunks around the destination are loaded with URGENT priority,
 * so they are ready when the player arrives instead of streaming in slowly.
 *
 * Optional settings.yml keys (defaults are used when missing, so your config stays untouched):
 *   teleport.preload-radius: 2             # chunks around the destination (2 = 5x5). 0 = off.
 *   teleport.preload-timeout-seconds: 5    # teleport anyway after this long
 */
public final class Teleports {
    private static final Method ASYNC = sucheAsync();
    private static final Method CHUNK_URGENT = sucheChunk(true);
    private static final Method CHUNK_PLAIN = sucheChunk(false);

    private Teleports() {
    }

    private static Method sucheAsync() {
        try {
            return Entity.class.getMethod("teleportAsync", Location.class);
        } catch (NoSuchMethodException e) {
            return null;
        }
    }

    private static Method sucheChunk(boolean urgent) {
        try {
            return urgent
                    ? World.class.getMethod("getChunkAtAsync", Integer.TYPE, Integer.TYPE, Boolean.TYPE, Boolean.TYPE)
                    : World.class.getMethod("getChunkAtAsync", Integer.TYPE, Integer.TYPE, Boolean.TYPE);
        } catch (NoSuchMethodException e) {
            return null;
        }
    }

    public static boolean async() {
        return ASYNC != null;
    }

    public static void nach(Plugin plugin, Entity entity, Location location, Consumer<Boolean> consumer) {
        if (entity == null || location == null) {
            melde(consumer, false);
            return;
        }

        int radius = setting(plugin, "teleport.preload-radius", 2, 0, 6);
        World world = location.getWorld();
        if (radius <= 0 || world == null || (CHUNK_URGENT == null && CHUNK_PLAIN == null)) {
            teleport(plugin, entity, location, consumer);
            return;
        }

        int timeout = setting(plugin, "teleport.preload-timeout-seconds", 5, 1, 30);
        int cx = location.getBlockX() >> 4;
        int cz = location.getBlockZ() >> 4;

        List<CompletableFuture<?>> loads = new ArrayList<>();
        // centre first, then the ring around it
        for (int d = 0; d <= radius; d++) {
            for (int dx = -d; dx <= d; dx++) {
                for (int dz = -d; dz <= d; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != d) continue;
                    CompletableFuture<?> f = load(world, cx + dx, cz + dz);
                    if (f != null) loads.add(f);
                }
            }
        }

        CompletableFuture.allOf(loads.toArray(new CompletableFuture[0]))
                .orTimeout(timeout, TimeUnit.SECONDS)
                .whenComplete((v, t) -> {
                    if (!plugin.isEnabled()) {
                        melde(consumer, false);
                        return;
                    }
                    try {
                        // back onto the player's own thread/region, then teleport
                        Scheduler.atEntity(plugin, entity, () -> teleport(plugin, entity, location, consumer));
                    } catch (RuntimeException e) {
                        teleport(plugin, entity, location, consumer);
                    }
                });
    }

    private static CompletableFuture<?> load(World world, int x, int z) {
        try {
            Object r = CHUNK_URGENT != null
                    ? CHUNK_URGENT.invoke(world, x, z, true, true)
                    : CHUNK_PLAIN.invoke(world, x, z, true);
            return r instanceof CompletableFuture ? (CompletableFuture<?>) r : null;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    private static int setting(Plugin plugin, String path, int def, int min, int max) {
        try {
            if (plugin instanceof RtpPlugin) {
                int v = ((RtpPlugin) plugin).settings().yaml().getInt(path, def);
                return Math.max(min, Math.min(max, v));
            }
        } catch (RuntimeException ignored) {
            // fall through to the default
        }
        return def;
    }

    private static void teleport(Plugin plugin, Entity entity, Location location, Consumer<Boolean> consumer) {
        if (ASYNC == null) {
            melde(consumer, entity.teleport(location));
            return;
        }
        try {
            Object r = ASYNC.invoke(entity, location);
            if (r instanceof CompletableFuture) {
                ((CompletableFuture<?>) r).thenAccept(o -> melde(consumer, Boolean.TRUE.equals(o)));
            } else {
                melde(consumer, true);
            }
        } catch (ReflectiveOperationException e) {
            plugin.getLogger().warning("teleportAsync not callable (" + e + ") - teleporting synchronously.");
            try {
                melde(consumer, entity.teleport(location));
            } catch (RuntimeException ex) {
                plugin.getLogger().warning("Teleport failed: " + ex);
                melde(consumer, false);
            }
        }
    }

    private static void melde(Consumer<Boolean> consumer, boolean ok) {
        if (consumer != null) consumer.accept(ok);
    }
}
