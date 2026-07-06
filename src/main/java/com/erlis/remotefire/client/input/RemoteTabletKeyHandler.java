package com.erlis.remotefire.client.input;

import com.erlis.remotefire.RemoteFire;
import net.minecraft.client.KeyMapping;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

@Mod.EventBusSubscriber(modid = RemoteFire.MODID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public class RemoteTabletKeyHandler {
    
    public static KeyMapping openTabletKey = new KeyMapping(
        "key.remotefire.open_tablet",
        GLFW.GLFW_KEY_U,
        "key.categories.misc"
    );
    
    @SubscribeEvent
    public static void registerKeys(RegisterKeyMappingsEvent event) {
        event.register(openTabletKey);
    }
}
