package com.erlis.remotefire.item;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;

import javax.annotation.Nullable;

import com.erlis.remotefire.RemoteFire;

import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public class RemoteTabletItem extends Item {

    private static final int   MAX_SWARM_SIZE = 5;
    private static final float ALT_STEP       = 10.0f;
    private static final float SPEED_STEP     = 0.1f;
    private static final float ALT_MIN        = 20.0f;
    private static final float ALT_MAX        = 1000.0f;
    private static final float SPEED_MIN      = 0.2f;
    private static final float SPEED_MAX      = 2.0f;

    private static final String VEHICLE_UUID_KEY    = "VehicleUUID";
    private static final String WEAPON_NAME_KEY     = "WeaponName";
    private static final String MISSILE_UUID_KEY    = "MissileUUID";
    private static final String TRACKING_MODE_KEY   = "TrackingMode";
    private static final String VEHICLE_CHUNK_X_KEY = "VehicleChunkX";
    private static final String VEHICLE_CHUNK_Z_KEY = "VehicleChunkZ";
    private static final String PROJECTILE_UUID_KEY = "ProjectileUUID";
    private static final String SCAN_FOR_PROJ_KEY   = "ScanForProjectile";
    private static final String SCAN_TICK_KEY       = "ScanStartTick";

    private static final String SWARM_LIST_KEY      = "SwarmUUIDs";
    private static final String SWARM_CHUNKS_KEY    = "SwarmChunks";
    private static final String SWARM_ALTITUDE_KEY  = "SwarmAltitude";
    private static final String SWARM_SPEED_KEY     = "SwarmSpeed";
    private static final String TABLET_RADIO_UUID_KEY = "TabletRadioUUID";

    private static final float  DEFAULT_ALTITUDE = 80.0f;
    private static final float  DEFAULT_SPEED    = 0.8f;

    private static final double MAX_RANGE  = 100000.0;
    private static final double LINK_RANGE = 8.0;

    // Barrage constants
    private static final double DEFAULT_BARRAGE_RADIUS = 30.0;
    private static final int DEFAULT_BARRAGE_ROUNDS = 16;

    private static final Map<UUID, ChunkPos> FORCED_VEHICLE_CHUNKS    = new HashMap<>();
    private static final Map<UUID, ChunkPos> FORCED_PROJECTILE_CHUNKS = new HashMap<>();
    private static final Map<UUID, UUID>     TRACKED_PROJECTILES      = new HashMap<>();
    private static final Map<UUID, Set<UUID>> PRE_FIRE_SNAPSHOTS      = new HashMap<>();
    private static final Map<UUID, GuidedMissileTracker> ACTIVE_MISSILES = new HashMap<>();
    private static final Map<UUID, LaunchSchedule> SCHEDULED_LAUNCHES = new HashMap<>();
    private static final Map<UUID, MissionTracker> ACTIVE_MISSIONS = new HashMap<>();
    private static final Queue<BarrageShot> BARRAGE_QUEUE = new LinkedList<>();
    private static final Map<UUID, Long> BARRAGE_RELOAD_TIMES = new HashMap<>();

    @Nullable
    private static Class<?> wrbChunkLoadManagerClass = null;
    private static boolean  wrbClmResolved           = false;

    public RemoteTabletItem(Properties properties) {
        super(properties);
    }

    private static class MissionTracker {
        UUID playerUUID;
        long launchTime;
        long etaArrival;
        Vec3 targetPos;
        int droneCount;
        
        MissionTracker(UUID player, long launch, long eta, Vec3 target, int count) {
            playerUUID = player;
            launchTime = launch;
            etaArrival = eta;
            targetPos = target;
            droneCount = count;
        }
    }

    private static class LaunchSchedule {
        UUID droneUUID;
        Vec3 targetPos;
        float speed, altitude;
        ServerPlayer player;
        ItemStack tablet;
        long scheduledTime;
        
        LaunchSchedule(UUID d, Vec3 t, float s, float a, ServerPlayer p, ItemStack st, long time) {
            droneUUID = d;
            targetPos = t;
            speed = s;
            altitude = a;
            player = p;
            tablet = st;
            scheduledTime = time;
        }
    }

    private static class BarrageShot {
        UUID vehicleUUID;
        Vec3 targetPos;
        long fireTime;
        String weaponName;
        int weaponSeat;
        ServerPlayer player;
        ItemStack tablet;
        int shotNumber;
        int totalShots;
        
        BarrageShot(UUID v, Vec3 t, long f, String w, int seat, ServerPlayer p, ItemStack st, int num, int total) {
            vehicleUUID = v;
            targetPos = t;
            fireTime = f;
            weaponName = w;
            weaponSeat = seat;
            player = p;
            tablet = st;
            shotNumber = num;
            totalShots = total;
        }
    }

    @Nullable
    private static Class<?> getWrbClm() {
        if (!wrbClmResolved) {
            wrbClmResolved = true;
            try {
                wrbChunkLoadManagerClass = Class.forName("ru.liko.wrbdrones.util.ChunkLoadManager");
            } catch (ClassNotFoundException e) {
                RemoteFire.LOGGER.warn("WRBDrones ChunkLoadManager not found — using setChunkForced fallback");
            }
        }
        return wrbChunkLoadManagerClass;
    }

    private static void ensureWrbChunkLoaded(Entity entity, ServerLevel serverLevel) {
        ChunkPos cp = entity.chunkPosition();
        Class<?> clm = getWrbClm();
        if (clm != null) {
            try {
                Method m = clm.getMethod("ensureChunksLoaded",
                        ServerLevel.class, int.class, ChunkPos.class);
                m.invoke(null, serverLevel, entity.getId(), cp);
                return;
            } catch (NoSuchMethodException ignored) {
                try {
                    Method m = clm.getMethod("ensureChunksLoaded",
                            ServerLevel.class, int.class, ChunkPos.class, int.class);
                    m.invoke(null, serverLevel, entity.getId(), cp, 2);
                    return;
                } catch (Exception e2) {}
            } catch (Exception e) {}
        }
        serverLevel.setChunkForced(cp.x, cp.z, true);
    }

    private static void releaseWrbChunk(Entity entity, ServerLevel serverLevel) {
        if (entity == null) return;
        ChunkPos cp = entity.chunkPosition();
        Class<?> clm = getWrbClm();
        if (clm != null) {
            try {
                Method m = clm.getMethod("releaseChunks", ServerLevel.class, int.class);
                m.invoke(null, serverLevel, entity.getId());
                return;
            } catch (Exception ignored) {}
        }
        serverLevel.setChunkForced(cp.x, cp.z, false);
    }

    @Override
    public void inventoryTick(ItemStack stack, Level level, Entity entity, int slot, boolean isSelected) {
        super.inventoryTick(stack, level, entity, slot, isSelected);
        if (level.isClientSide() || !(entity instanceof ServerPlayer player)) return;

        ServerLevel serverLevel = (ServerLevel) level;
        UUID playerUUID = player.getUUID();

        List<UUID> toRemove = new ArrayList<>();
        for (Map.Entry<UUID, LaunchSchedule> entry : SCHEDULED_LAUNCHES.entrySet()) {
            LaunchSchedule schedule = entry.getValue();
            if (serverLevel.getGameTime() >= schedule.scheduledTime) {
                Entity drone = serverLevel.getEntity(schedule.droneUUID);
                if (drone != null && !drone.isRemoved()) {
                    launchSingleShahed(drone, schedule.targetPos, schedule.speed, 
                                      schedule.altitude, schedule.player, schedule.tablet);
                }
                toRemove.add(entry.getKey());
            }
        }
        toRemove.forEach(SCHEDULED_LAUNCHES::remove);

     // ===== PROCESS BARRAGE SHOTS =====
        List<BarrageShot> toFire = new ArrayList<>();
        for (BarrageShot shot : BARRAGE_QUEUE) {
            if (serverLevel.getGameTime() >= shot.fireTime) {
                Entity vehicle = serverLevel.getEntity(shot.vehicleUUID);
                if (vehicle != null && !vehicle.isRemoved()) {
                    RemoteFire.LOGGER.info(String.format("BARRAGE: Firing round %d/%d at (%.0f, %.0f, %.0f)", 
                            shot.shotNumber + 1, shot.totalShots, shot.targetPos.x, shot.targetPos.y, shot.targetPos.z));
                    
                    // FORCE LOAD CHUNKS
                    int chunkX = (int)(shot.targetPos.x / 16.0);
                    int chunkZ = (int)(shot.targetPos.z / 16.0);
                    ChunkPos targetChunk = new ChunkPos(chunkX, chunkZ);
                    serverLevel.getChunkSource().addRegionTicket(
                            net.minecraft.server.level.TicketType.PLAYER, targetChunk, 3, targetChunk);
                    
                    ChunkPos vehicleChunk = vehicle.chunkPosition();
                    serverLevel.getChunkSource().addRegionTicket(
                            net.minecraft.server.level.TicketType.PLAYER, vehicleChunk, 3, vehicleChunk);
                    
                    // TRY TO ROTATE TURRET (NEW!)
                    rotateTurretToTarget(vehicle, shot.targetPos, shot.weaponSeat);
                    
                    // Also set target position as backup
                    updateVehicleAim(vehicle, shot.targetPos);
                    
                    // Fire after a small delay to let rotation apply
                    try {
                        Thread.sleep(100);
                    } catch (InterruptedException e) {}
                    
                    try {
                        vehicle.getClass().getMethod("vehicleShoot", LivingEntity.class, String.class)
                                .invoke(vehicle, shot.player, shot.weaponName);
                        RemoteFire.LOGGER.info("✓ Shot fired successfully");
                    } catch (Exception e) {
                        RemoteFire.LOGGER.warn("Failed to fire barrage shot: " + e.getMessage());
                    }
                }
                toFire.add(shot);
            }
        }
        toFire.forEach(BARRAGE_QUEUE::remove);

        ACTIVE_MISSIONS.remove(playerUUID);

        boolean linked = getLinkedVehicleUUID(stack) != null || !getSwarmUUIDs(stack).isEmpty();
        if (linked) stack.getOrCreateTag().putInt("CustomModelData", 1);
        else        stack.getOrCreateTag().remove("CustomModelData");

        List<UUID> swarm = getSwarmUUIDs(stack);
        if (!swarm.isEmpty()) {
            if (level.getGameTime() % 20 == 0) {
                renewAllSwarmChunks(stack, serverLevel);
            }

            List<UUID> toRemoveSwarm = new ArrayList<>();
            for (UUID sid : swarm) {
                Entity shahed = serverLevel.getEntity(sid);
                if (shahed != null && shahed.isRemoved()) toRemoveSwarm.add(sid);
            }
            for (UUID sid : toRemoveSwarm) {
                Entity shahed = serverLevel.getEntity(sid);
                if (shahed != null) releaseWrbChunk(shahed, serverLevel);
                removeFromSwarmList(stack, sid);
            }
            return;
        }

        UUID vehicleUUID = getLinkedVehicleUUID(stack);
        if (vehicleUUID == null) return;

        if (level.getGameTime() % 20 == 0) ensureVehicleChunkForced(stack, playerUUID, serverLevel);

        Entity vehicle = serverLevel.getEntity(vehicleUUID);
        if (vehicle == null || vehicle.isRemoved()) {
            performFullUnlink(stack, playerUUID, serverLevel);
            return;
        }

        if (stack.getOrCreateTag().getBoolean(SCAN_FOR_PROJ_KEY)) {
            long scanStart = stack.getOrCreateTag().getLong(SCAN_TICK_KEY);
            if (level.getGameTime() - scanStart > 10) {
                stack.getOrCreateTag().putBoolean(SCAN_FOR_PROJ_KEY, false);
            } else {
                Set<UUID> snapshot = PRE_FIRE_SNAPSHOTS.get(playerUUID);
                if (snapshot != null) {
                    UUID projUUID = findNewProjectile(serverLevel, vehicle, snapshot);
                    if (projUUID != null) {
                        TRACKED_PROJECTILES.put(playerUUID, projUUID);
                        PRE_FIRE_SNAPSHOTS.remove(playerUUID);
                        stack.getOrCreateTag().putBoolean(SCAN_FOR_PROJ_KEY, false);
                        stack.getOrCreateTag().putUUID(PROJECTILE_UUID_KEY, projUUID);
                    }
                }
            }
        }

        tickProjectileChunk(stack, playerUUID, serverLevel, player);

        boolean isHolding = player.getMainHandItem() == stack || player.getOffhandItem() == stack;
        if (isHolding && isTrackingMissile(stack)) updateMissileGuidance(stack, player, level);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide()) return InteractionResultHolder.pass(stack);

        ServerLevel serverLevel = (ServerLevel) level;
        UUID playerUUID = player.getUUID();

        if (player.isShiftKeyDown()) {
            if (!getSwarmUUIDs(stack).isEmpty()) {
                clearAllSwarm(stack, serverLevel);
            } else if (getLinkedVehicleUUID(stack) != null) {
                unlinkVehicle(stack, player, serverLevel);
            }
            return InteractionResultHolder.success(stack);
        }

        List<UUID> swarm = getSwarmUUIDs(stack);
        if (!swarm.isEmpty()) {
            Entity nearby = findNearbyUnlinkedShahed(level, player, swarm);
            if (nearby != null && swarm.size() < MAX_SWARM_SIZE) {
                addToSwarm(stack, nearby, player, serverLevel);
                return InteractionResultHolder.success(stack);
            }
            launchSwarm(stack, swarm, player, serverLevel);
            return InteractionResultHolder.success(stack);
        }

        UUID vehicleLink = getLinkedVehicleUUID(stack);
        if (vehicleLink == null) {
            Entity nearbyShahed = findNearbyUnlinkedShahed(level, player, Collections.emptyList());
            if (nearbyShahed != null) {
                addToSwarm(stack, nearbyShahed, player, serverLevel);
                return InteractionResultHolder.success(stack);
            }

            AABB box = player.getBoundingBox().inflate(LINK_RANGE);
            List<Entity> nearbyVehicles = level.getEntities(player, box, this::isVehicle);
            if (!nearbyVehicles.isEmpty()) {
                linkToVehicle(stack, nearbyVehicles.get(0), player, serverLevel);
                return InteractionResultHolder.success(stack);
            }

            return InteractionResultHolder.fail(stack);
        }

        ensureVehicleChunkForced(stack, playerUUID, serverLevel);
        Entity vehicle = serverLevel.getEntity(vehicleLink);
        if (vehicle == null) {
            performFullUnlink(stack, playerUUID, serverLevel);
            return InteractionResultHolder.fail(stack);
        }
        if (player.distanceTo(vehicle) > MAX_RANGE) {
            return InteractionResultHolder.fail(stack);
        }
        boolean ok = fireVehicleWeapon(vehicle, player, stack, serverLevel);
        return ok ? InteractionResultHolder.success(stack) : InteractionResultHolder.fail(stack);
    }

    public void adjustAltitude(ItemStack stack, Player player, float delta) {
        float next = Math.max(ALT_MIN, Math.min(ALT_MAX, getAltitude(stack) + delta));
        stack.getOrCreateTag().putFloat(SWARM_ALTITUDE_KEY, next);
    }

    public void adjustSpeed(ItemStack stack, Player player, float delta) {
        float next = Math.max(SPEED_MIN, Math.min(SPEED_MAX, getSpeed(stack) + delta));
        stack.getOrCreateTag().putFloat(SWARM_SPEED_KEY, next);
    }

    public float getAltitude(ItemStack stack) {
        CompoundTag tag = stack.getTag();
        float alt = (tag != null && tag.contains("SwarmAltitude")) ? tag.getFloat("SwarmAltitude") : 80.0f;
        RemoteFire.LOGGER.info("getAltitude called, returning: " + alt);
        return alt;
    }

    public float getSpeed(ItemStack stack) {
        CompoundTag tag = stack.getTag();
        float spd = (tag != null && tag.contains("SwarmSpeed")) ? tag.getFloat("SwarmSpeed") : 0.8f;
        RemoteFire.LOGGER.info("getSpeed called, returning: " + spd);
        return spd;
    }

    private String getOrCreateTabletRadioId(ItemStack stack) {
        CompoundTag tag = stack.getOrCreateTag();
        if (!tag.contains(TABLET_RADIO_UUID_KEY)) {
            tag.putString(TABLET_RADIO_UUID_KEY, UUID.randomUUID().toString());
        }
        return tag.getString(TABLET_RADIO_UUID_KEY);
    }

    private List<UUID> getSwarmUUIDs(ItemStack stack) {
        CompoundTag tag = stack.getTag();
        if (tag == null || !tag.contains(SWARM_LIST_KEY, Tag.TAG_LIST)) return new ArrayList<>();
        ListTag list = tag.getList(SWARM_LIST_KEY, Tag.TAG_STRING);
        List<UUID> out = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            try { out.add(UUID.fromString(list.getString(i))); } catch (Exception ignored) {}
        }
        return out;
    }

    private void saveSwarmUUIDs(ItemStack stack, List<UUID> uuids) {
        ListTag list = new ListTag();
        for (UUID u : uuids) list.add(StringTag.valueOf(u.toString()));
        stack.getOrCreateTag().put(SWARM_LIST_KEY, list);
    }

    private void saveSwarmChunk(ItemStack stack, int index, ChunkPos cp) {
        CompoundTag tag = stack.getOrCreateTag();
        ListTag chunks = tag.contains(SWARM_CHUNKS_KEY, Tag.TAG_LIST)
                ? tag.getList(SWARM_CHUNKS_KEY, Tag.TAG_COMPOUND) : new ListTag();
        while (chunks.size() <= index) chunks.add(new CompoundTag());
        CompoundTag entry = new CompoundTag();
        entry.putInt("X", cp.x);
        entry.putInt("Z", cp.z);
        chunks.set(index, entry);
        tag.put(SWARM_CHUNKS_KEY, chunks);
    }

    @Nullable
    private Entity findNearbyUnlinkedShahed(Level level, Player player, List<UUID> exclude) {
        AABB box = player.getBoundingBox().inflate(LINK_RANGE);
        return level.getEntities(player, box, e -> isWrbShahed(e) && !exclude.contains(e.getUUID()))
                .stream().findFirst().orElse(null);
    }

    private boolean isWrbShahed(Entity e) {
        return e.getClass().getName().equals("ru.liko.wrbdrones.entity.Shahed136Entity");
    }

    private void addToSwarm(ItemStack stack, Entity shahed, Player player, ServerLevel serverLevel) {
        try {
            Method m = shahed.getClass().getMethod("isLaunched");
            if ((boolean) m.invoke(shahed)) {
                return;
            }
        } catch (Exception ignored) {}

        List<UUID> swarm = getSwarmUUIDs(stack);
        if (swarm.contains(shahed.getUUID())) {
            return;
        }

        swarm.add(shahed.getUUID());
        saveSwarmUUIDs(stack, swarm);

        int idx = swarm.size() - 1;
        ChunkPos cp = shahed.chunkPosition();
        saveSwarmChunk(stack, idx, cp);

        ensureWrbChunkLoaded(shahed, serverLevel);

        String radioId = getOrCreateTabletRadioId(stack);
        try {
            shahed.getClass().getMethod("setLinkedRadioUUID", String.class).invoke(shahed, radioId);
        } catch (Exception e) {}

        player.sendSystemMessage(Component.literal(
                String.format("✓ Drone linked! [%d/%d]", swarm.size(), MAX_SWARM_SIZE))
                .withStyle(ChatFormatting.GREEN));
    }

    private void removeFromSwarmList(ItemStack stack, UUID shahedUUID) {
        List<UUID> swarm = getSwarmUUIDs(stack);
        swarm.remove(shahedUUID);
        saveSwarmUUIDs(stack, swarm);
    }

    private void renewAllSwarmChunks(ItemStack stack, ServerLevel serverLevel) {
        CompoundTag tag = stack.getTag();
        if (tag == null) return;

        List<UUID> swarm = getSwarmUUIDs(stack);
        ListTag chunks = tag.contains(SWARM_CHUNKS_KEY, Tag.TAG_LIST)
                ? tag.getList(SWARM_CHUNKS_KEY, Tag.TAG_COMPOUND) : new ListTag();

        for (int i = 0; i < swarm.size(); i++) {
            Entity e = serverLevel.getEntity(swarm.get(i));
            if (e != null && !e.isRemoved()) {
                ChunkPos liveChunk = e.chunkPosition();
                saveSwarmChunk(stack, i, liveChunk);
                ensureWrbChunkLoaded(e, serverLevel);
            } else if (i < chunks.size()) {
                CompoundTag entry = chunks.getCompound(i);
                ChunkPos bootChunk = new ChunkPos(entry.getInt("X"), entry.getInt("Z"));
                serverLevel.setChunkForced(bootChunk.x, bootChunk.z, true);
            }
        }
    }

    private void clearAllSwarm(ItemStack stack, ServerLevel serverLevel) {
        List<UUID> swarm = getSwarmUUIDs(stack);
        for (UUID sid : swarm) {
            Entity e = serverLevel.getEntity(sid);
            if (e != null) releaseWrbChunk(e, serverLevel);
        }
        CompoundTag tag = stack.getTag();
        if (tag != null && tag.contains(SWARM_CHUNKS_KEY, Tag.TAG_LIST)) {
            ListTag chunks = tag.getList(SWARM_CHUNKS_KEY, Tag.TAG_COMPOUND);
            for (int i = 0; i < chunks.size(); i++) {
                CompoundTag entry = chunks.getCompound(i);
                serverLevel.setChunkForced(entry.getInt("X"), entry.getInt("Z"), false);
            }
        }
        if (tag != null) {
            tag.remove(SWARM_LIST_KEY);
            tag.remove(SWARM_CHUNKS_KEY);
            tag.remove("CustomModelData");
        }
    }

    private void preloadDroneRegion(ItemStack stack, ServerLevel serverLevel) {
        List<UUID> swarm = getSwarmUUIDs(stack);
        CompoundTag tag = stack.getTag();
        if (tag == null || swarm.isEmpty()) return;
        
        ListTag chunks = tag.contains(SWARM_CHUNKS_KEY, Tag.TAG_LIST)
                ? tag.getList(SWARM_CHUNKS_KEY, Tag.TAG_COMPOUND) : new ListTag();
        
        for (int i = 0; i < swarm.size() && i < chunks.size(); i++) {
            CompoundTag entry = chunks.getCompound(i);
            int cx = entry.getInt("X");
            int cz = entry.getInt("Z");
            
            for (int dx = -3; dx <= 3; dx++) {
                for (int dz = -3; dz <= 3; dz++) {
                    serverLevel.setChunkForced(cx + dx, cz + dz, true);
                }
            }
            
            serverLevel.getChunkSource().addRegionTicket(
                    net.minecraft.server.level.TicketType.PLAYER,
                    new ChunkPos(cx, cz), 3, new ChunkPos(cx, cz));
        }
    }

    private void releasePreloadRegion(ItemStack stack, ServerLevel serverLevel) {
        CompoundTag tag = stack.getTag();
        if (tag == null) return;
        
        ListTag chunks = tag.contains(SWARM_CHUNKS_KEY, Tag.TAG_LIST)
                ? tag.getList(SWARM_CHUNKS_KEY, Tag.TAG_COMPOUND) : new ListTag();
        
        for (int i = 0; i < chunks.size(); i++) {
            CompoundTag entry = chunks.getCompound(i);
            int cx = entry.getInt("X");
            int cz = entry.getInt("Z");
            
            for (int dx = -3; dx <= 3; dx++) {
                for (int dz = -3; dz <= 3; dz++) {
                    serverLevel.setChunkForced(cx + dx, cz + dz, false);
                }
            }
            
            serverLevel.getChunkSource().removeRegionTicket(
                    net.minecraft.server.level.TicketType.PLAYER,
                    new ChunkPos(cx, cz), 3, new ChunkPos(cx, cz));
        }
    }

    private void launchSwarm(ItemStack stack, List<UUID> swarm, Player player, ServerLevel serverLevel) {
        float altitude = getAltitude(stack);
        float speed    = getSpeed(stack);
        Vec3  target   = getPlayerLookTarget(player);

        renewAllSwarmChunks(stack, serverLevel);
        preloadDroneRegion(stack, serverLevel);
        
        long launchTime = serverLevel.getGameTime() + 5;
        
        int scheduled = 0;
        for (int i = 0; i < swarm.size(); i++) {
            UUID sid = swarm.get(i);
            long staggeredTime = launchTime + (i * 10);
            SCHEDULED_LAUNCHES.put(sid, new LaunchSchedule(
                    sid, target, speed, altitude, (ServerPlayer) player, stack, staggeredTime));
            scheduled++;
        }

        clearAllSwarm(stack, serverLevel);

        player.sendSystemMessage(Component.literal("🚀 Swarm has started!")
                .withStyle(ChatFormatting.GOLD));
    }

    private boolean launchSingleShahed(Entity shahedEntity, Vec3 targetPos,
            float speed, float altitude, Player player, ItemStack stack) {
        Class<?> cls = shahedEntity.getClass();
        try {
            try {
                Method isLaunched = cls.getMethod("isLaunched");
                if ((boolean) isLaunched.invoke(shahedEntity)) return false;
            } catch (Exception ignored) {}

            RemoteFire.LOGGER.info("=== SETTING DRONE PARAMETERS ===");
            RemoteFire.LOGGER.info("Target: " + targetPos);
            cls.getMethod("setTargetPos", double.class, double.class, double.class)
                    .invoke(shahedEntity, targetPos.x, targetPos.y, targetPos.z);

            RemoteFire.LOGGER.info("Setting altitude: " + altitude);
            cls.getMethod("setSetAltitude", float.class).invoke(shahedEntity, altitude);

            RemoteFire.LOGGER.info("Setting speed: " + speed);
            cls.getMethod("setSetSpeed", float.class).invoke(shahedEntity, speed);

            try { cls.getMethod("setEvasiveMode", boolean.class).invoke(shahedEntity, false); }
            catch (Exception ignored) {}

            try {
                String radioId = getOrCreateTabletRadioId(stack);
                cls.getMethod("setLinkedRadioUUID", String.class).invoke(shahedEntity, radioId);
            } catch (Exception ignored) {}

            try {
                Object getAlt = cls.getMethod("getSetAltitude").invoke(shahedEntity);
                Object getSpd = cls.getMethod("getSetSpeed").invoke(shahedEntity);
                RemoteFire.LOGGER.info("Verified - Altitude: " + getAlt + " | Speed: " + getSpd);
            } catch (Exception e) {
                RemoteFire.LOGGER.warn("Could not verify values");
            }

            RemoteFire.LOGGER.info("Launching...");
            cls.getMethod("launch").invoke(shahedEntity);
            RemoteFire.LOGGER.info("=== LAUNCH COMPLETE ===");
            return true;

        } catch (Exception e) {
            RemoteFire.LOGGER.error("Launch failed: ", e);
            e.printStackTrace();
            return false;
        }
    }
    
    private boolean isPLZHowitzer(Entity vehicle) {
        String className = vehicle.getClass().getName();
        // Check if it's Plz05Entity
        return className.contains("Plz05Entity");
    }

    public void fireAreaSaturationBarrage(ItemStack stack, Entity vehicle, ServerPlayer player,
            ServerLevel serverLevel, Vec3 targetCenter,
            double radiusMeters, int shotCount,
            String weaponName, int weaponSeat) {

		if (!isPLZHowitzer(vehicle)) {
		player.sendSystemMessage(Component.literal("❌ This barrage system only works with PLZ howitzers!")
		.withStyle(ChatFormatting.RED));
		return;
		}
		
		if (weaponName == null) {
		player.sendSystemMessage(Component.literal("No weapon linked!")
		.withStyle(ChatFormatting.RED));
		return;
		}
		
		RemoteFire.LOGGER.info("=== BARRAGE INITIATED (PLZ-05) ===");
		RemoteFire.LOGGER.info("Center: " + targetCenter);
		RemoteFire.LOGGER.info("Radius: " + radiusMeters + " blocks");
		RemoteFire.LOGGER.info("Rounds: " + shotCount);
		
		// PRE-LOAD ALL BARRAGE AREA CHUNKS
		int radiusChunks = (int) Math.ceil(radiusMeters / 16.0) + 3;
		ChunkPos centerChunk = new ChunkPos((int)(targetCenter.x / 16.0), (int)(targetCenter.z / 16.0));
		
		for (int dx = -radiusChunks; dx <= radiusChunks; dx++) {
		for (int dz = -radiusChunks; dz <= radiusChunks; dz++) {
		ChunkPos cp = new ChunkPos(centerChunk.x + dx, centerChunk.z + dz);
		serverLevel.getChunkSource().addRegionTicket(
		net.minecraft.server.level.TicketType.PLAYER, cp, 3, cp);
		}
		}
		
		long ticksBetweenShots = 150;
		
		// Calculate shell positions with spread
		for (int i = 0; i < shotCount; i++) {
		double angle = (i * 360.0 / shotCount);
		double distance = radiusMeters * (0.5 + Math.random() * 1.5);
		
		double offsetX = Math.cos(Math.toRadians(angle)) * distance;
		double offsetZ = Math.sin(Math.toRadians(angle)) * distance;
		
		double scatter = radiusMeters * 2.4;
		offsetX += (Math.random() - 0.5) * scatter * 2.0;
		offsetZ += (Math.random() - 0.5) * scatter * 2.0;
		
		double verticalSpread = (Math.random() - 0.5) * 20.0;
		
		Vec3 spreadTarget = targetCenter.add(offsetX, verticalSpread, offsetZ);
		
		long fireTime = serverLevel.getGameTime() + (i * ticksBetweenShots);
		
		BARRAGE_QUEUE.add(new BarrageShot(
		vehicle.getUUID(),
		spreadTarget,
		fireTime,
		weaponName,
		weaponSeat,
		player,
		stack,
		i,
		shotCount
		));
		
		RemoteFire.LOGGER.info(String.format("BARRAGE: Queued round %d/%d at (%.0f, %.0f, %.0f) [Angle: %.1f°]",
		i + 1, shotCount, spreadTarget.x, spreadTarget.y, spreadTarget.z, angle));
		}
		
		player.sendSystemMessage(Component.literal(
		String.format("🎯 ARTILLERY BARRAGE INCOMING!\n📍 Center: %.0f, %.0f, %.0f\n💥 %d rounds with turret rotation",
		targetCenter.x, targetCenter.y, targetCenter.z, shotCount))
		.withStyle(ChatFormatting.RED));
		}
    
    private static void forceChunkLoaded(ServerLevel serverLevel, Vec3 position) {
        ChunkPos cp = new ChunkPos(
                (int)(position.x / 16.0),
                (int)(position.z / 16.0)
        );
        serverLevel.getChunkSource().addRegionTicket(
                net.minecraft.server.level.TicketType.PLAYER,
                cp, 2, cp);
    }

    /**
     * Releases forced chunks around a position
     */
    private static void releaseChunkLoaded(ServerLevel serverLevel, Vec3 position) {
        ChunkPos cp = new ChunkPos(
                (int)(position.x / 16.0),
                (int)(position.z / 16.0)
        );
        serverLevel.getChunkSource().removeRegionTicket(
                net.minecraft.server.level.TicketType.PLAYER,
                cp, 2, cp);
    }
    
    /**
     * Attempts to rotate turret to face a target using various methods
     */
    private static void rotateTurretToTarget(Entity vehicle, Vec3 targetPos, int weaponSeat) {
        Vec3 vehiclePos = vehicle.position();
        Vec3 direction = targetPos.subtract(vehiclePos).normalize();
        
        double yaw = Math.atan2(direction.z, direction.x);
        double pitch = Math.asin(direction.y);
        
        RemoteFire.LOGGER.info(String.format("Attempting turret rotation - Yaw: %.2f, Pitch: %.2f", yaw, pitch));
        
        // Method 1: setYaw/setPitch
        try {
            vehicle.getClass().getMethod("setYaw", float.class).invoke(vehicle, (float) yaw);
            vehicle.getClass().getMethod("setPitch", float.class).invoke(vehicle, (float) pitch);
            RemoteFire.LOGGER.info("✓ Rotation via setYaw/setPitch");
            return;
        } catch (Exception ignored) {}
        
        // Method 2: setRotation
        try {
            vehicle.getClass().getMethod("setRotation", float.class, float.class)
                    .invoke(vehicle, (float) yaw, (float) pitch);
            RemoteFire.LOGGER.info("✓ Rotation via setRotation");
            return;
        } catch (Exception ignored) {}
        
        // Method 3: setTurretYaw/setTurretPitch per seat
        try {
            vehicle.getClass().getMethod("setTurretYaw", int.class, float.class)
                    .invoke(vehicle, weaponSeat, (float) yaw);
            vehicle.getClass().getMethod("setTurretPitch", int.class, float.class)
                    .invoke(vehicle, weaponSeat, (float) pitch);
            RemoteFire.LOGGER.info("✓ Rotation via setTurretYaw/setTurretPitch");
            return;
        } catch (Exception ignored) {}
        
        // Method 4: setWeaponYaw/setWeaponPitch
        try {
            vehicle.getClass().getMethod("setWeaponYaw", int.class, float.class)
                    .invoke(vehicle, weaponSeat, (float) yaw);
            vehicle.getClass().getMethod("setWeaponPitch", int.class, float.class)
                    .invoke(vehicle, weaponSeat, (float) pitch);
            RemoteFire.LOGGER.info("✓ Rotation via setWeaponYaw/setWeaponPitch");
            return;
        } catch (Exception ignored) {}
        
        // Method 5: Use entity rotation (yaw)
        try {
            vehicle.setYRot((float) Math.toDegrees(yaw));
            RemoteFire.LOGGER.info("✓ Rotation via setYRot");
            return;
        } catch (Exception ignored) {}
        
        RemoteFire.LOGGER.warn("⚠ Could not find turret rotation method!");
    }

    private static void updateVehicleAim(Entity vehicle, Vec3 targetPos) {
        try {
            vehicle.getClass().getMethod("setTargetPos", double.class, double.class, double.class)
                    .invoke(vehicle, targetPos.x, targetPos.y, targetPos.z);
        } catch (Exception e1) {
            try {
                vehicle.getClass().getMethod("setTargetPos", Vec3.class)
                        .invoke(vehicle, targetPos);
            } catch (Exception e2) {
                RemoteFire.LOGGER.debug("Could not aim vehicle at target");
            }
        }
    }

    public void linkToVehicle(ItemStack stack, Entity vehicle, Player player, ServerLevel serverLevel) {
        CompoundTag tag = stack.getOrCreateTag();
        tag.putUUID(VEHICLE_UUID_KEY, vehicle.getUUID());
        ChunkPos chunkPos = vehicle.chunkPosition();
        tag.putInt(VEHICLE_CHUNK_X_KEY, chunkPos.x);
        tag.putInt(VEHICLE_CHUNK_Z_KEY, chunkPos.z);

        serverLevel.getChunkSource().addRegionTicket(
                net.minecraft.server.level.TicketType.PLAYER, chunkPos, 2, chunkPos);
        FORCED_VEHICLE_CHUNKS.put(player.getUUID(), chunkPos);

        String weaponName = null; int weaponSeat = -1;
        try {
            Object ti = vehicle.getClass().getMethod("getTurretControllerIndex").invoke(vehicle);
            if (ti instanceof Integer) {
                String w = getGunName(vehicle, (Integer) ti);
                if (w != null && !w.isEmpty()) { weaponName = w; weaponSeat = (Integer) ti; }
            }
        } catch (Exception ignored) {}
        if (weaponName == null) {
            for (int i = 0; i < 6; i++) {
                String w = getGunName(vehicle, i);
                if (w != null && !w.isEmpty()) { weaponName = w; weaponSeat = i; break; }
            }
        }
        if (weaponName != null) {
            tag.putString(WEAPON_NAME_KEY, weaponName);
            tag.putInt("WeaponSeat", weaponSeat);
        }
    }

    private void unlinkVehicle(ItemStack stack, Player player, ServerLevel serverLevel) {
        if (getLinkedVehicleUUID(stack) != null) {
            performFullUnlink(stack, player.getUUID(), serverLevel);
        }
    }

    private void performFullUnlink(ItemStack stack, UUID playerUUID, ServerLevel serverLevel) {
        ChunkPos old = FORCED_VEHICLE_CHUNKS.remove(playerUUID);
        if (old != null) serverLevel.getChunkSource().removeRegionTicket(
                net.minecraft.server.level.TicketType.PLAYER, old, 2, old);

        ChunkPos oldProj = FORCED_PROJECTILE_CHUNKS.remove(playerUUID);
        if (oldProj != null) serverLevel.getChunkSource().removeRegionTicket(
                net.minecraft.server.level.TicketType.PLAYER, oldProj, 2, oldProj);

        TRACKED_PROJECTILES.remove(playerUUID);
        PRE_FIRE_SNAPSHOTS.remove(playerUUID);
        ACTIVE_MISSILES.remove(playerUUID);

        CompoundTag tag = stack.getTag();
        if (tag != null) for (String k : new String[]{
                VEHICLE_UUID_KEY, WEAPON_NAME_KEY, MISSILE_UUID_KEY, TRACKING_MODE_KEY,
                VEHICLE_CHUNK_X_KEY, VEHICLE_CHUNK_Z_KEY, PROJECTILE_UUID_KEY,
                SCAN_FOR_PROJ_KEY, SCAN_TICK_KEY, "WeaponSeat", "CustomModelData"
        }) tag.remove(k);
    }

    private boolean fireVehicleWeapon(Entity vehicle, Player player, ItemStack stack, ServerLevel serverLevel) {
        String weaponName = getWeaponName(stack);
        int weaponSeat    = getWeaponSeat(stack);
        UUID playerUUID   = player.getUUID();

        if (!checkCanShoot(vehicle, weaponName, weaponSeat, player)) {
            return false;
        }
        if (getAmmoCount(vehicle, weaponName) <= 0) {
            return false;
        }

        PRE_FIRE_SNAPSHOTS.put(playerUUID, snapshotNearbyProjectiles(serverLevel, vehicle));
        try {
            if (isGuidedWeapon(weaponName)) {
                vehicle.getClass().getMethod("vehicleShoot",
                        LivingEntity.class, UUID.class, Vec3.class)
                       .invoke(vehicle, player, player.getUUID(), getPlayerLookTarget(player));
            } else {
                vehicle.getClass().getMethod("vehicleShoot",
                        LivingEntity.class, String.class)
                       .invoke(vehicle, player, weaponName);
            }
        } catch (Exception e) {
            return false;
        }

        stack.getOrCreateTag().putBoolean(SCAN_FOR_PROJ_KEY, true);
        stack.getOrCreateTag().putLong(SCAN_TICK_KEY, vehicle.level().getGameTime());
        return true;
    }

    private void ensureVehicleChunkForced(ItemStack stack, UUID playerUUID, ServerLevel serverLevel) {
        CompoundTag tag = stack.getTag();
        if (tag == null || !tag.contains(VEHICLE_CHUNK_X_KEY)) return;
        ChunkPos cp = new ChunkPos(tag.getInt(VEHICLE_CHUNK_X_KEY), tag.getInt(VEHICLE_CHUNK_Z_KEY));
        serverLevel.getChunkSource().addRegionTicket(
                net.minecraft.server.level.TicketType.PLAYER, cp, 2, cp);
        FORCED_VEHICLE_CHUNKS.put(playerUUID, cp);
    }
    

    // ── Helicopter methods removed ─────────────────────────────────────

        private void tickProjectileChunk(ItemStack stack, UUID playerUUID, ServerLevel serverLevel, Player player) {
        UUID projUUID = TRACKED_PROJECTILES.get(playerUUID);
        if (projUUID == null) {
            CompoundTag tag = stack.getTag();
            if (tag != null && tag.hasUUID(PROJECTILE_UUID_KEY)) {
                projUUID = tag.getUUID(PROJECTILE_UUID_KEY);
                TRACKED_PROJECTILES.put(playerUUID, projUUID);
            }
        }
        if (projUUID == null) return;

        Entity proj = serverLevel.getEntity(projUUID);
        if (proj == null || proj.isRemoved()) {
            ChunkPos old = FORCED_PROJECTILE_CHUNKS.remove(playerUUID);
            if (old != null) serverLevel.getChunkSource().removeRegionTicket(
                    net.minecraft.server.level.TicketType.PLAYER, old, 2, old);
            TRACKED_PROJECTILES.remove(playerUUID);
            stack.getOrCreateTag().remove(PROJECTILE_UUID_KEY);
            return;
        }

        ChunkPos cur = FORCED_PROJECTILE_CHUNKS.get(playerUUID);
        ChunkPos now = proj.chunkPosition();
        if (!now.equals(cur)) {
            if (cur != null) serverLevel.getChunkSource().removeRegionTicket(
                    net.minecraft.server.level.TicketType.PLAYER, cur, 2, cur);
            serverLevel.getChunkSource().addRegionTicket(
                    net.minecraft.server.level.TicketType.PLAYER, now, 2, now);
            FORCED_PROJECTILE_CHUNKS.put(playerUUID, now);
        } else {
            serverLevel.getChunkSource().addRegionTicket(
                    net.minecraft.server.level.TicketType.PLAYER, now, 2, now);
        }
    }

    private Set<UUID> snapshotNearbyProjectiles(ServerLevel serverLevel, Entity vehicle) {
        Set<UUID> s = new HashSet<>();
        serverLevel.getEntities(vehicle, vehicle.getBoundingBox().inflate(30), this::isProjectile)
                   .forEach(e -> s.add(e.getUUID()));
        return s;
    }

    @Nullable
    private UUID findNewProjectile(ServerLevel serverLevel, Entity vehicle, Set<UUID> before) {
        return serverLevel.getEntities(vehicle, vehicle.getBoundingBox().inflate(60),
                        e -> isProjectile(e) && !before.contains(e.getUUID()))
                .stream().findFirst().map(Entity::getUUID).orElse(null);
    }

    private boolean isProjectile(Entity e) {
        String n = e.getClass().getName().toLowerCase();
        return n.contains("bullet") || n.contains("missile") || n.contains("shell") ||
               n.contains("rocket") || n.contains("projectile") || n.contains("round") ||
               n.contains("mortar") || n.contains("grenade");
    }

    private boolean isTrackingMissile(ItemStack stack) {
        CompoundTag tag = stack.getTag();
        return tag != null && tag.getBoolean(TRACKING_MODE_KEY);
    }

    private void stopMissileTracking(ItemStack stack) {
        CompoundTag tag = stack.getTag();
        if (tag != null) { tag.remove(MISSILE_UUID_KEY); tag.putBoolean(TRACKING_MODE_KEY, false); }
    }

    private void updateMissileGuidance(ItemStack stack, ServerPlayer player, Level level) {
        CompoundTag tag = stack.getTag();
        if (tag == null || !tag.hasUUID(MISSILE_UUID_KEY)) return;
        Entity missile = ((ServerLevel) level).getEntity(tag.getUUID(MISSILE_UUID_KEY));
        if (missile == null || missile.isRemoved()) {
            stopMissileTracking(stack); ACTIVE_MISSILES.remove(player.getUUID()); return;
        }
        GuidedMissileTracker tr = ACTIVE_MISSILES.get(player.getUUID());
        if (tr != null && System.currentTimeMillis() - tr.startTime > 30000) {
            stopMissileTracking(stack); ACTIVE_MISSILES.remove(player.getUUID()); return;
        }
        Vec3 t = getPlayerLookTarget(player);
        try { missile.getClass().getMethod("setTargetPos", Vec3.class).invoke(missile, t); }
        catch (NoSuchMethodException e) {
            try { missile.getClass().getMethod("setTarget", Vec3.class).invoke(missile, t); }
            catch (Exception ignored) {}
        } catch (Exception ignored) {}
    }

    private boolean checkCanShoot(Entity vehicle, String weaponName, int seatIndex, Player player) {
        boolean heatOK = true;
        try {
            Object h = vehicle.getClass().getMethod("getWeaponHeat", int.class).invoke(vehicle, seatIndex);
            if (h instanceof Integer) heatOK = ((Integer) h) <= 0;
        } catch (Exception ignored) {
            try {
                Object h = vehicle.getClass().getMethod("getWeaponHeat", String.class).invoke(vehicle, weaponName);
                if (h instanceof Integer) heatOK = ((Integer) h) <= 0;
            } catch (Exception ignored2) {}
        }
        boolean ammoOK = getAmmoCount(vehicle, weaponName) > 0;
        if (!ammoOK) {
            try {
                Object a = vehicle.getClass().getMethod("getAmmoCount", int.class).invoke(vehicle, seatIndex);
                if (a instanceof Integer) ammoOK = ((Integer) a) > 0;
            } catch (Exception ignored) {}
        }
        return heatOK && ammoOK;
    }

    public static void onPlayerLogout(UUID playerUUID, ServerLevel serverLevel) {
        for (Map<UUID, ChunkPos> map : List.of(FORCED_VEHICLE_CHUNKS, FORCED_PROJECTILE_CHUNKS)) {
            ChunkPos cp = map.remove(playerUUID);
            if (cp != null) serverLevel.getChunkSource().removeRegionTicket(
                    net.minecraft.server.level.TicketType.PLAYER, cp, 2, cp);
        }
        TRACKED_PROJECTILES.remove(playerUUID);
        PRE_FIRE_SNAPSHOTS.remove(playerUUID);
        ACTIVE_MISSILES.remove(playerUUID);
        ACTIVE_MISSIONS.remove(playerUUID);
    }

    @Nullable
    public UUID getLinkedVehicleUUID(ItemStack stack) {
        CompoundTag t = stack.getTag();
        return (t != null && t.hasUUID(VEHICLE_UUID_KEY)) ? t.getUUID(VEHICLE_UUID_KEY) : null;
    }

    @Nullable 
    public String getWeaponName(ItemStack stack) {
        CompoundTag t = stack.getTag();
        return (t != null && t.contains(WEAPON_NAME_KEY)) ? t.getString(WEAPON_NAME_KEY) : null;
    }

    public int getWeaponSeat(ItemStack stack) {
        CompoundTag t = stack.getTag();
        return (t != null && t.contains("WeaponSeat")) ? t.getInt("WeaponSeat") : 0;
    }

    private boolean isVehicle(Entity e) {
        String n = e.getClass().getName().toLowerCase();
        return n.contains("vehicle") || n.contains("tank") || n.contains("mortar") || n.contains("turret");
    }

    @Nullable 
    private String getGunName(Entity vehicle, int seatIndex) {
        try {
            Object r = vehicle.getClass().getMethod("getGunName", int.class).invoke(vehicle, seatIndex);
            return r instanceof String ? (String) r : null;
        } catch (Exception e) { return null; }
    }

    private boolean isGuidedWeapon(String w) {
        if (w == null) return false;
        String l = w.toLowerCase();
        return l.contains("tow") || l.contains("missile") || l.contains("javelin") ||
               l.contains("atgm") || l.contains("wire") || l.contains("igla") ||
               l.contains("kornet") || l.contains("spike");
    }

    public static Vec3 getPlayerLookTarget(Player player) {
        Vec3 eye  = player.getEyePosition();
        Vec3 look = player.getLookAngle();
        Vec3 far  = eye.add(look.scale(MAX_RANGE));
        net.minecraft.world.phys.BlockHitResult hit = player.level().clip(
                new net.minecraft.world.level.ClipContext(eye, far,
                        net.minecraft.world.level.ClipContext.Block.OUTLINE,
                        net.minecraft.world.level.ClipContext.Fluid.NONE, player));
        Vec3 pos = hit.getLocation();
        return pos.distanceTo(eye) < 10.0 ? far : pos;
    }

    private int getAmmoCount(Entity vehicle, String weaponName) {
        if (weaponName == null) return 0;
        try {
            Object r = vehicle.getClass().getMethod("getAmmoCount", String.class).invoke(vehicle, weaponName);
            return r instanceof Integer ? (Integer) r : 0;
        } catch (Exception e) { return 0; }
    }

    public Vec3 getPlayerLookTargetPublic(Player player) {
        return getPlayerLookTarget(player);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level,
                                 List<Component> tooltip, TooltipFlag flag) {
        List<UUID> swarm = getSwarmUUIDs(stack);
        UUID vehicleUUID = getLinkedVehicleUUID(stack);

        if (!swarm.isEmpty()) {
            tooltip.add(Component.literal("Mode: 🐝 Drone Swarm").withStyle(ChatFormatting.LIGHT_PURPLE));
            tooltip.add(Component.literal(String.format("Drones: %d / %d linked", swarm.size(), MAX_SWARM_SIZE))
                    .withStyle(ChatFormatting.GREEN));
            tooltip.add(Component.literal(String.format("✈ Altitude: %.0f blocks  ⚡ Speed: %.1f",
                    getAltitude(stack), getSpeed(stack))).withStyle(ChatFormatting.AQUA));
        } else if (vehicleUUID != null) {
            tooltip.add(Component.literal("Status: ✓ Linked (vehicle)").withStyle(ChatFormatting.GREEN));
            tooltip.add(Component.literal("📡 Chunk force-loaded").withStyle(ChatFormatting.AQUA));
        } else {
            tooltip.add(Component.literal("Status: Not linked").withStyle(ChatFormatting.RED));
        }
    }

    private static class GuidedMissileTracker {
        final UUID missileUUID;
        final long startTime;
        GuidedMissileTracker(UUID u, long t) { missileUUID = u; startTime = t; }
    }
}