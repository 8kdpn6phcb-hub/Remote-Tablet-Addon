package com.erlis.remotefire.network;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.network.NetworkEvent;
import com.erlis.remotefire.item.RemoteTabletItem;

import java.util.function.Supplier;

public class TabletSettingsPacket {
    private float altitude;
    private float speed;

    public TabletSettingsPacket(float altitude, float speed) {
        this.altitude = altitude;
        this.speed = speed;
    }

    public static void encode(TabletSettingsPacket msg, FriendlyByteBuf buf) {
        buf.writeFloat(msg.altitude);
        buf.writeFloat(msg.speed);
    }

    public static TabletSettingsPacket decode(FriendlyByteBuf buf) {
        float altitude = buf.readFloat();
        float speed = buf.readFloat();
        return new TabletSettingsPacket(altitude, speed);
    }

    public static boolean handle(TabletSettingsPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            var player = ctx.get().getSender();
            if (player != null) {
                ItemStack tablet = null;
                if (player.getMainHandItem().getItem() instanceof RemoteTabletItem) {
                    tablet = player.getMainHandItem();
                } else if (player.getOffhandItem().getItem() instanceof RemoteTabletItem) {
                    tablet = player.getOffhandItem();
                }

                if (tablet != null) {
                    CompoundTag tag = tablet.getOrCreateTag();
                    tag.putFloat("SwarmAltitude", msg.altitude);
                    tag.putFloat("SwarmSpeed", msg.speed);
                }
            }
        });
        return true;
    }
}