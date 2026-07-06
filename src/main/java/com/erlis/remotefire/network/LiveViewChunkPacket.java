package com.erlis.remotefire.network;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.erlis.remotefire.item.RemoteTabletItem;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraftforge.network.NetworkEvent;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * Sent by the client every couple of seconds while Live View is open. The
 * server refreshes a short-lived "someone is here" chunk ticket around the
 * vehicle's CURRENT position (it can be moving), so the feed doesn't drop
 * out just because the real player wandered far enough away for those
 * chunks to unload normally.
 *
 * No explicit "stop" message is needed: TicketType.PLAYER tickets expire
 * on their own after a short timeout, so if the client stops sending
 * these (Live View closed, player disconnected, whatever), the forced
 * chunks simply age out by themselves a few seconds later.
 */
public class LiveViewChunkPacket {

    /** How many chunks out from the vehicle to keep loaded. 6 gives a
     *  comfortable margin around a vehicle that might be moving. */
    private static final int RADIUS_CHUNKS = 6;

    public static void encode(LiveViewChunkPacket msg, FriendlyByteBuf buf) {
    }

    public static LiveViewChunkPacket decode(FriendlyByteBuf buf) {
        return new LiveViewChunkPacket();
    }

    public static boolean handle(LiveViewChunkPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            ServerPlayer player = ctx.get().getSender();
            if (player == null) return;

            RemoteTabletItem item;
            ItemStack tablet = player.getMainHandItem();
            if (tablet.getItem() instanceof RemoteTabletItem mainItem) {
                item = mainItem;
            } else {
                tablet = player.getOffhandItem();
                if (!(tablet.getItem() instanceof RemoteTabletItem offItem)) return;
                item = offItem;
            }

            UUID vehicleUUID = item.getLinkedVehicleUUID(tablet);
            if (vehicleUUID == null) return;

            Entity target = null;
            ServerLevel targetLevel = null;
            for (ServerLevel level : player.server.getAllLevels()) {
                Entity e = level.getEntity(vehicleUUID);
                if (e != null && !e.isRemoved()) {
                    target = e;
                    targetLevel = level;
                    break;
                }
            }

            if (!(target instanceof VehicleEntity vehicle) || targetLevel == null) return;

            ChunkPos center = new ChunkPos(vehicle.blockPosition());
            for (int dx = -RADIUS_CHUNKS; dx <= RADIUS_CHUNKS; dx++) {
                for (int dz = -RADIUS_CHUNKS; dz <= RADIUS_CHUNKS; dz++) {
                    ChunkPos cp = new ChunkPos(center.x + dx, center.z + dz);
                    targetLevel.getChunkSource().addRegionTicket(TicketType.PLAYER, cp, 3, cp);
                }
            }
        });
        ctx.get().setPacketHandled(true);
        return true;
    }
}
