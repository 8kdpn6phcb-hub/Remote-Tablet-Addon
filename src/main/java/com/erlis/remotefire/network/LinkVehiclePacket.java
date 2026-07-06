package com.erlis.remotefire.network;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.erlis.remotefire.RemoteFire;
import com.erlis.remotefire.item.RemoteTabletItem;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.network.NetworkEvent;

import java.util.UUID;
import java.util.function.Supplier;

/** Links the held tablet to an SBW vehicle the player is looking at. */
public class LinkVehiclePacket {

    private final UUID vehicleUUID;

    public LinkVehiclePacket(UUID vehicleUUID) {
        this.vehicleUUID = vehicleUUID;
    }

    public static void encode(LinkVehiclePacket msg, FriendlyByteBuf buf) {
        buf.writeUUID(msg.vehicleUUID);
    }

    public static LinkVehiclePacket decode(FriendlyByteBuf buf) {
        return new LinkVehiclePacket(buf.readUUID());
    }

    public static boolean handle(LinkVehiclePacket msg, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            ServerPlayer player = ctx.get().getSender();
            if (player == null) return;

            Entity target = null;
            ServerLevel targetLevel = null;
            for (ServerLevel level : player.server.getAllLevels()) {
                Entity e = level.getEntity(msg.vehicleUUID);
                if (e != null && !e.isRemoved() && e instanceof VehicleEntity) {
                    target = e;
                    targetLevel = level;
                    break;
                }
            }

            if (target == null || targetLevel == null) {
                player.sendSystemMessage(Component.literal(
                    "§c[RemoteFire] Vehicle not found or not linkable."));
                return;
            }

            ItemStack tablet = player.getMainHandItem();
            if (!(tablet.getItem() instanceof RemoteTabletItem item)) {
                tablet = player.getOffhandItem();
                if (!(tablet.getItem() instanceof RemoteTabletItem offItem)) {
                    player.sendSystemMessage(Component.literal(
                        "§c[RemoteFire] Hold the Remote Tablet to link!"));
                    return;
                }
                offItem.linkToVehicle(tablet, target, player, targetLevel);
            } else {
                item.linkToVehicle(tablet, target, player, targetLevel);
            }

            player.sendSystemMessage(Component.literal(
                "§a[RemoteFire] Vehicle linked! §7(chunks force-loaded)"));
            RemoteFire.LOGGER.info("[LinkVehiclePacket] {} linked tablet to {}",
                player.getName().getString(), msg.vehicleUUID);
        });
        ctx.get().setPacketHandled(true);
        return true;
    }
}
