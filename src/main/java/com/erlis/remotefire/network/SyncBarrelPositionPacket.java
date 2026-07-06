package com.erlis.remotefire.network;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.network.NetworkEvent;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * Synchronizes barrel position after chunk reload.
 * 
 * When a chunk unloads and reloads, the vehicle respawns but the barrel visual
 * resets. However, the server still has the old firing direction cached.
 * This packet resync the barrel to prevent "ghost shots" where the vehicle
 * shoots at the old angle even though the barrel looks straight.
 */
public class SyncBarrelPositionPacket {
    private UUID vehicleUUID;
    private float gunXRot;
    private float gunYRot;

    public SyncBarrelPositionPacket(UUID vehicleUUID, float gunXRot, float gunYRot) {
        this.vehicleUUID = vehicleUUID;
        this.gunXRot = gunXRot;
        this.gunYRot = gunYRot;
    }

    public static void encode(SyncBarrelPositionPacket msg, FriendlyByteBuf buf) {
        buf.writeUUID(msg.vehicleUUID);
        buf.writeFloat(msg.gunXRot);
        buf.writeFloat(msg.gunYRot);
    }

    public static SyncBarrelPositionPacket decode(FriendlyByteBuf buf) {
        return new SyncBarrelPositionPacket(buf.readUUID(), buf.readFloat(), buf.readFloat());
    }

    public static boolean handle(SyncBarrelPositionPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            ServerPlayer player = ctx.get().getSender();
            if (player == null) return;

            Entity target = null;
            for (ServerLevel level : player.server.getAllLevels()) {
                Entity e = level.getEntity(msg.vehicleUUID);
                if (e != null && !e.isRemoved()) { target = e; break; }
            }

            if (target instanceof VehicleEntity vehicle) {
                // ✅ Force server to reset barrel to current actual position
                // This prevents "ghost shots" where vehicle shoots at old angle
                vehicle.setGunXRot(msg.gunXRot);
                vehicle.setGunYRot(msg.gunYRot);
            }
        });
        ctx.get().setPacketHandled(true);
        return true;
    }
}
