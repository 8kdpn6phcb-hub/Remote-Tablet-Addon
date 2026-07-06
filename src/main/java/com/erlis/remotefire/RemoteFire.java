package com.erlis.remotefire;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.erlis.remotefire.init.ModItems;
import com.erlis.remotefire.network.NetworkHandler;

import net.minecraft.world.item.CreativeModeTabs;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

@Mod("remotefire")
public class RemoteFire {

    public static final String MODID = "remotefire";
    public static final Logger LOGGER = LogManager.getLogger();

    public RemoteFire() {
        IEventBus modEventBus = FMLJavaModLoadingContext.get().getModEventBus();

        ModItems.ITEMS.register(modEventBus);
        NetworkHandler.register(modEventBus);

        modEventBus.addListener(this::addCreative);

        LOGGER.info("[RemoteFire] Mod initialized.");
    }

    private void addCreative(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) {
            event.accept(ModItems.REMOTE_TABLET);
        }
    }
}
