package com.erlis.remotefire.client.input;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.erlis.remotefire.RemoteFire;
import com.erlis.remotefire.client.screen.RemoteTabletScreen;
import com.erlis.remotefire.item.RemoteTabletItem;
import com.erlis.remotefire.network.LinkVehiclePacket;
import com.erlis.remotefire.network.NetworkHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = RemoteFire.MODID, value = Dist.CLIENT)
public class ClientInputHandler {

    @SubscribeEvent
    public static void onKeyInput(InputEvent.Key event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;

        if (RemoteTabletKeyHandler.openTabletKey != null
                && RemoteTabletKeyHandler.openTabletKey.consumeClick()) {
            ItemStack main = mc.player.getMainHandItem();
            ItemStack off  = mc.player.getOffhandItem();

            if (main.getItem() instanceof RemoteTabletItem) {
                mc.setScreen(new RemoteTabletScreen(main));
            } else if (off.getItem() instanceof RemoteTabletItem) {
                mc.setScreen(new RemoteTabletScreen(off));
            }
        }
    }

    @SubscribeEvent
    public static void onRightClick(InputEvent.InteractionKeyMappingTriggered event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;

        ItemStack tablet = mc.player.getMainHandItem();
        if (!(tablet.getItem() instanceof RemoteTabletItem)) {
            tablet = mc.player.getOffhandItem();
        }
        if (!(tablet.getItem() instanceof RemoteTabletItem)) return;

        if (mc.hitResult == null || mc.hitResult.getType() != net.minecraft.world.phys.HitResult.Type.ENTITY) {
            return;
        }

        Entity target = ((net.minecraft.world.phys.EntityHitResult) mc.hitResult).getEntity();
        if (target instanceof VehicleEntity) {
            RemoteFire.LOGGER.info("[ClientInput] Linking tablet to vehicle {}", target.getUUID());
            NetworkHandler.INSTANCE.sendToServer(new LinkVehiclePacket(target.getUUID()));
            event.setCanceled(true);
        }
    }
}
