package com.erlis.remotefire.network;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.erlis.remotefire.item.RemoteTabletItem;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkEvent;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * Triggers an area barrage - multiple shots at spread positions.
 * Uses REAL SuperWarfare API: vehicleShoot()
 */
public class BarragePacket {
    private double radius;
    private int rounds;
    
    public BarragePacket(double radius, int rounds) {
        this.radius = radius;
        this.rounds = rounds;
    }
    
    public static void encode(BarragePacket msg, FriendlyByteBuf buf) {
        buf.writeDouble(msg.radius);
        buf.writeInt(msg.rounds);
    }
    
    public static BarragePacket decode(FriendlyByteBuf buf) {
        double radius = buf.readDouble();
        int rounds = buf.readInt();
        return new BarragePacket(radius, rounds);
    }
    
    public static boolean handle(BarragePacket msg, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            ServerPlayer player = ctx.get().getSender();
            if (player != null) {
                ServerLevel serverLevel = player.serverLevel();
                
                ItemStack tablet = player.getMainHandItem();
                if (!(tablet.getItem() instanceof RemoteTabletItem)) {
                    tablet = player.getOffhandItem();
                }
                
                if (tablet.getItem() instanceof RemoteTabletItem tabletItem) {
                    UUID vehicleUUID = tabletItem.getLinkedVehicleUUID(tablet);
                    
                    if (vehicleUUID != null) {
                        Entity vehicle = serverLevel.getEntity(vehicleUUID);
                        
                        if (vehicle != null && !vehicle.isRemoved() && vehicle instanceof VehicleEntity sbwVehicle) {
                            Vec3 targetCenter = tabletItem.getPlayerLookTargetPublic(player);
                            
                            // Fire multiple shots at random positions around the target
                            for (int i = 0; i < msg.rounds; i++) {
                                double angle = (i * 360.0 / msg.rounds);
                                double distance = msg.radius * (0.5 + Math.random() * 1.5);
                                
                                double offsetX = Math.cos(Math.toRadians(angle)) * distance;
                                double offsetZ = Math.sin(Math.toRadians(angle)) * distance;
                                
                                double scatter = msg.radius * 2.4;
                                offsetX += (Math.random() - 0.5) * scatter * 2.0;
                                offsetZ += (Math.random() - 0.5) * scatter * 2.0;
                                
                                double verticalSpread = (Math.random() - 0.5) * 20.0;
                                
                                Vec3 spreadTarget = targetCenter.add(offsetX, verticalSpread, offsetZ);
                                
                                // ✅ REAL SuperWarfare API: vehicleShoot(player, uuid, targetPos)
                                sbwVehicle.vehicleShoot((LivingEntity) player, player.getUUID(), spreadTarget);
                                
                                // Small delay between shots
                                try {
                                    Thread.sleep(50);
                                } catch (InterruptedException e) {
                                    Thread.currentThread().interrupt();
                                }
                            }
                        }
                    }
                }
            }
        });
        return true;
    }
}
