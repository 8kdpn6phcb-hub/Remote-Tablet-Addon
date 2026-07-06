package com.erlis.remotefire.client.event;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.erlis.remotefire.RemoteFire;
import com.erlis.remotefire.item.RemoteTabletItem;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Keeps every vehicle currently linked to a Remote Tablet force-loaded at
 * ALL times — not just while Live View is open — so the vehicle keeps
 * ticking (holding its position, turret aim, everything about it)
 * instead of unloading and resetting whenever the real player wanders
 * far enough away for its chunk to unload normally.
 *
 * Important: the vehicle's turret rotation is NOT written to NBT by
 * SuperbWarfare (verified against its source), so once a chunk genuinely
 * unloads and reloads, that state is gone for good — there is no "restore
 * it afterward" fix. The only real fix is preventing the unload from ever
 * happening while the tablet is linked, which is what this class does.
 *
 * This runs continuously on the server as long as a player is carrying a
 * linked tablet, whether or not its screen is currently open. Live View
 * separately requests a much bigger radius (see LiveViewChunkPacket) for
 * actually seeing the terrain while the feed is open; this handler's job
 * is only to keep the vehicle itself alive in the background.
 *
 * Uses the same self-expiring TicketType.PLAYER as everywhere else in
 * this mod: if a player logs off, drops the tablet, or unlinks it, this
 * loop simply stops refreshing that vehicle's ticket and it unloads
 * normally a short time later — nothing is left permanently force-loaded.
 */
@Mod.EventBusSubscriber(modid = RemoteFire.MODID)
public class VehicleKeepLoadedHandler {

    /** Small — just enough to keep the vehicle's own chunk loaded and
     *  ticking. Not meant for visibility, only survival. */
    private static final int KEEP_ALIVE_RADIUS = 1;

    /** Refresh every second; PLAYER tickets last well longer than that,
     *  so this comfortably keeps them alive without spamming the ticket
     *  system every tick. */
    private static final int REFRESH_INTERVAL_TICKS = 20;

    private static int tickCounter = 0;

    /** Last known chunk position per vehicle. Lets us force a chunk back
     *  open (reviving the vehicle from disk) even after it's already
     *  unloaded, since level.getEntity() only finds entities currently in
     *  memory and gives us nothing to point a new ticket at otherwise. */
    private static final Map<UUID, LastSeen> lastKnown = new HashMap<>();

    private record LastSeen(ResourceKey<Level> dimension, ChunkPos chunk) {}

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        if (++tickCounter < REFRESH_INTERVAL_TICKS) return;
        tickCounter = 0;

        Set<UUID> handled = new HashSet<>();

        for (ServerPlayer player : event.getServer().getPlayerList().getPlayers()) {
            UUID vehicleUUID = getLinkedVehicleUUID(player);
            if (vehicleUUID == null) continue;
            if (!handled.add(vehicleUUID)) continue;

            boolean found = false;
            for (ServerLevel level : event.getServer().getAllLevels()) {
                Entity e = level.getEntity(vehicleUUID);
                if (e instanceof VehicleEntity vehicle && !vehicle.isRemoved()) {
                    keepAlive(level, vehicle.blockPosition());
                    lastKnown.put(vehicleUUID, new LastSeen(level.dimension(), new ChunkPos(vehicle.blockPosition())));
                    found = true;
                    break;
                }
            }

            if (!found) {
                // Not currently in memory — fall back to the last position
                // we saw it at and force THAT chunk back open. If it's still
                // there on disk this brings it back; next tick we'll find it
                // live again via getEntity() above and refresh the cache.
                LastSeen last = lastKnown.get(vehicleUUID);
                if (last != null) {
                    ServerLevel level = event.getServer().getLevel(last.dimension());
                    if (level != null) {
                        level.getChunkSource().addRegionTicket(TicketType.PLAYER, last.chunk(), 3, last.chunk());
                        RemoteFire.LOGGER.info("[KeepLoaded] {} not currently in memory, forcing chunk {} back open",
                                vehicleUUID, last.chunk());
                    }
                } else {
                    RemoteFire.LOGGER.warn("[KeepLoaded] linked vehicle {} not found and no last-known " +
                            "position cached yet (tablet was likely linked while already out of range)",
                            vehicleUUID);
                }
            }
        }
    }

    private static void keepAlive(ServerLevel level, BlockPos pos) {
        ChunkPos center = new ChunkPos(pos);
        for (int dx = -KEEP_ALIVE_RADIUS; dx <= KEEP_ALIVE_RADIUS; dx++) {
            for (int dz = -KEEP_ALIVE_RADIUS; dz <= KEEP_ALIVE_RADIUS; dz++) {
                ChunkPos cp = new ChunkPos(center.x + dx, center.z + dz);
                level.getChunkSource().addRegionTicket(TicketType.PLAYER, cp, 3, cp);
            }
        }
    }

    private static UUID getLinkedVehicleUUID(ServerPlayer player) {
        ItemStack main = player.getMainHandItem();
        if (main.getItem() instanceof RemoteTabletItem item) {
            UUID id = item.getLinkedVehicleUUID(main);
            if (id != null) return id;
        }
        ItemStack off = player.getOffhandItem();
        if (off.getItem() instanceof RemoteTabletItem item) {
            return item.getLinkedVehicleUUID(off);
        }
        return null;
    }
}
