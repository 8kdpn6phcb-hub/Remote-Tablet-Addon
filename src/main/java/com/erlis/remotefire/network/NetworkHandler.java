package com.erlis.remotefire.network;

import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;
import net.minecraft.resources.ResourceLocation;

public class NetworkHandler {
    private static final String PROTOCOL_VERSION = "1";
    public static final SimpleChannel INSTANCE = NetworkRegistry.newSimpleChannel(
            new ResourceLocation("remotefire", "messages"),
            () -> PROTOCOL_VERSION,
            PROTOCOL_VERSION::equals,
            PROTOCOL_VERSION::equals
    );

    private static int packetId = 0;

    public static void register(IEventBus modEventBus) {
        // NudgeGunPacket - rotates barrel for live view correction
        INSTANCE.messageBuilder(NudgeGunPacket.class, packetId++, NetworkDirection.PLAY_TO_SERVER)
                .decoder(NudgeGunPacket::decode)
                .encoder(NudgeGunPacket::encode)
                .consumerMainThread(NudgeGunPacket::handle)
                .add();

        // LinkVehiclePacket - links a vehicle to the tablet
        INSTANCE.messageBuilder(LinkVehiclePacket.class, packetId++, NetworkDirection.PLAY_TO_SERVER)
                .decoder(LinkVehiclePacket::decode)
                .encoder(LinkVehiclePacket::encode)
                .consumerMainThread(LinkVehiclePacket::handle)
                .add();

        // FireWeaponPacket - fires the vehicle's weapon once
        INSTANCE.messageBuilder(FireWeaponPacket.class, packetId++, NetworkDirection.PLAY_TO_SERVER)
                .decoder(FireWeaponPacket::decode)
                .encoder(FireWeaponPacket::encode)
                .consumerMainThread(FireWeaponPacket::handle)
                .add();

        // BarragePacket - fires multiple rounds at spread positions
        INSTANCE.messageBuilder(BarragePacket.class, packetId++, NetworkDirection.PLAY_TO_SERVER)
                .decoder(BarragePacket::decode)
                .encoder(BarragePacket::encode)
                .consumerMainThread(BarragePacket::handle)
                .add();

        // LiveViewChunkPacket - force chunk loading for live view
        INSTANCE.messageBuilder(LiveViewChunkPacket.class, packetId++, NetworkDirection.PLAY_TO_SERVER)
                .decoder(LiveViewChunkPacket::decode)
                .encoder(LiveViewChunkPacket::encode)
                .consumerMainThread(LiveViewChunkPacket::handle)
                .add();

        // TabletSettingsPacket - sync tablet settings
        INSTANCE.messageBuilder(TabletSettingsPacket.class, packetId++, NetworkDirection.PLAY_TO_SERVER)
                .decoder(TabletSettingsPacket::decode)
                .encoder(TabletSettingsPacket::encode)
                .consumerMainThread(TabletSettingsPacket::handle)
                .add();

        // SyncBarrelPositionPacket - fix barrel position after chunk reload
        INSTANCE.messageBuilder(SyncBarrelPositionPacket.class, packetId++, NetworkDirection.PLAY_TO_SERVER)
                .decoder(SyncBarrelPositionPacket::decode)
                .encoder(SyncBarrelPositionPacket::encode)
                .consumerMainThread(SyncBarrelPositionPacket::handle)
                .add();
    }
}
