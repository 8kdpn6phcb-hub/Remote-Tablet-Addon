package com.erlis.remotefire.network;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.erlis.remotefire.item.RemoteTabletItem;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.network.NetworkEvent;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * Rotates the turret of a linked vehicle by small increments.
 * Uses REAL SuperWarfare API: setTurretXRot, setTurretYRot
 */
public class NudgeGunPacket {

    public static final byte UP    = 0;
    public static final byte DOWN  = 1;
    public static final byte LEFT  = 2;
    public static final byte RIGHT = 3;

    private static final float STEP_DEGREES = 1.25f;

    private final byte direction;

    public NudgeGunPacket(byte direction) {
        this.direction = direction;
    }

    public static void encode(NudgeGunPacket msg, FriendlyByteBuf buf) {
        buf.writeByte(msg.direction);
    }

    public static NudgeGunPacket decode(FriendlyByteBuf buf) {
        return new NudgeGunPacket(buf.readByte());
    }

    public static boolean handle(NudgeGunPacket msg, Supplier<NetworkEvent.Context> ctx) {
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
            for (ServerLevel level : player.server.getAllLevels()) {
                Entity e = level.getEntity(vehicleUUID);
                if (e != null && !e.isRemoved()) { target = e; break; }
            }

            if (!(target instanceof VehicleEntity vehicle)) return;

            // ✅ REAL SuperWarfare API for turret rotation
            switch (msg.direction) {
            case UP -> vehicle.setTurretXRot(Mth.clamp(
                    vehicle.getTurretXRot() + STEP_DEGREES,
                    -vehicle.getTurretMaxPitch(), -vehicle.getTurretMinPitch()));
            case DOWN -> vehicle.setTurretXRot(Mth.clamp(
                    vehicle.getTurretXRot() - STEP_DEGREES,
                    -vehicle.getTurretMaxPitch(), -vehicle.getTurretMinPitch()));
            case LEFT -> vehicle.setTurretYRot(Mth.clamp(
                    vehicle.getTurretYRot() - STEP_DEGREES,
                    -vehicle.getTurretMaxYaw(), -vehicle.getTurretMinYaw()));
            case RIGHT -> vehicle.setTurretYRot(Mth.clamp(
                    vehicle.getTurretYRot() + STEP_DEGREES,
                    -vehicle.getTurretMaxYaw(), -vehicle.getTurretMinYaw()));
        }
        });
        ctx.get().setPacketHandled(true);
        return true;
    }
}
