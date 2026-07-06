package com.erlis.remotefire.init;

import com.erlis.remotefire.RemoteFire;
import com.erlis.remotefire.item.RemoteTabletItem;
import net.minecraft.world.item.Item;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public class ModItems {

    public static final DeferredRegister<Item> ITEMS =
        DeferredRegister.create(ForgeRegistries.ITEMS, RemoteFire.MODID);

    public static final RegistryObject<Item> REMOTE_TABLET = ITEMS.register("remote_tablet",
        () -> new RemoteTabletItem(new Item.Properties().stacksTo(1)));
}
