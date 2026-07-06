package com.erlis.remotefire.network;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.erlis.remotefire.item.RemoteTabletItem;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.network.NetworkEvent;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * Fires the linked vehicle's weapon once.
 * Uses the REAL SuperWarfare API: vehicleShoot(LivingEntity, UUID, Vec3)
 */
public class FireWeaponPacket {
    public FireWeaponPacket() {}

    public static void encode(FireWeaponPacket msg, FriendlyByteBuf buf) {}

    public static FireWeaponPacket decode(FriendlyByteBuf buf) {
        return new FireWeaponPacket();
    }

    public static boolean handle(FireWeaponPacket msg, Supplier<NetworkEvent.Context> ctx) {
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

            // ✅ THE REAL API: vehicleShoot(player, player.getUUID(), target)
            // This tells SuperWarfare to fire the vehicle's currently selected weapon
            vehicle.vehicleShoot((LivingEntity) player, player.getUUID(), item.getPlayerLookTargetPublic(player));
        });
        ctx.get().setPacketHandled(true);
        return true;
    }
}
