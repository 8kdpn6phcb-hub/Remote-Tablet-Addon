package com.erlis.remotefire.client.liveview;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * Tracks whether the player is currently "inside" a linked vehicle's gunsight
 * via Live View. Entering just swaps the render camera to the vehicle entity
 * (the same mechanism spectator mode uses) — no server round trip needed to
 * start, since the vehicle is already synced to the client at this range.
 *
 * The camera's look direction is driven server-side by the vehicle's own
 * turretXRot/turretYRot (SBW overrides getViewXRot/getViewYRot to return
 * those), so nudging the turret via NudgeGunPacket is what actually turns
 * the view — see NudgeGunPacket.
 */
@OnlyIn(Dist.CLIENT)
public class LiveViewManager {

    private static boolean active = false;
    private static UUID vehicleUUID = null;
    private static ItemStack tabletStack = null;

    // Timestamps used by LiveViewOverlay to briefly flash the pressed arrow.
    public static volatile long lastNudgeUp = 0;
    public static volatile long lastNudgeDown = 0;
    public static volatile long lastNudgeLeft = 0;
    public static volatile long lastNudgeRight = 0;

    private LiveViewManager() {}

    public static boolean isActive() {
        return active;
    }

    public static UUID getVehicleUUID() {
        return vehicleUUID;
    }

    public static ItemStack getTabletStack() {
        return tabletStack;
    }

    /** Attempts to enter Live View on the given linked vehicle. */
    public static void activate(ItemStack tablet, UUID vehicle) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;

        Entity target = findVehicle(mc, vehicle);
        if (target == null) {
            mc.player.sendSystemMessage(Component.literal(
                    "\u00a7c[RemoteFire] Vehicle is out of range for Live View."));
            return;
        }

        tabletStack = tablet;
        vehicleUUID = vehicle;
        mc.setCameraEntity(target);
        active = true;
    }

    public static void deactivate() {
        if (!active) return;
        Minecraft mc = Minecraft.getInstance();
        active = false;
        vehicleUUID = null;
        tabletStack = null;
        if (mc.player != null) {
            mc.setCameraEntity(mc.player);
        }
    }

    @Nullable
    private static Entity findVehicle(Minecraft mc, UUID uuid) {
        if (mc.player == null || mc.level == null || uuid == null) return null;
        return mc.level.getEntities(mc.player, mc.player.getBoundingBox().inflate(256),
                        e -> e.getUUID().equals(uuid))
                .stream().findFirst().orElse(null);
    }

    /** Called every client tick; drops out of Live View if the vehicle disappears. */
    public static void tick() {
        if (!active) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            deactivate();
            return;
        }
        Entity vehicle = findVehicle(mc, vehicleUUID);
        if (vehicle == null || vehicle.isRemoved()) {
            mc.player.sendSystemMessage(Component.literal(
                    "\u00a7c[RemoteFire] Live View ended \u2014 vehicle out of range or destroyed."));
            deactivate();
        }
    }
}
