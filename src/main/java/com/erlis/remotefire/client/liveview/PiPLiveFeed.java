package com.erlis.remotefire.client.liveview;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import org.joml.Matrix4f;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.entity.Entity;

import javax.annotation.Nullable;
import java.util.function.Function;

/**
 * Renders a *second*, off-screen pass of the world from a vehicle's own
 * turret-seat viewpoint and exposes it as a texture, so it can be drawn as
 * a small window inside the tablet GUI while the player's own first-person
 * view stays on screen behind it.
 *
 * How this actually gets SuperbWarfare's real camera math to run:
 * SuperbWarfare's own CameraMixin only computes the correct seat camera
 * position/rotation/zoom when {@code player.getVehicle() instanceof
 * VehicleEntity} is true — i.e. only for a genuinely seated passenger. So
 * rather than reimplementing that transform math ourselves (which was the
 * source of earlier bugs — wrong camera placement, entities not culled
 * correctly, "duplicate vehicle" artifacts), we very briefly make the real
 * player an actual passenger of the vehicle's turret seat, client-side
 * only, for the duration of this one render call, then immediately
 * dismount them. SuperbWarfare's {@code entityIndexOverride} hook (its own
 * client-only seat-assignment override, meant for exactly this kind of
 * local seat bookkeeping) lets us target the turret seat specifically
 * rather than "whatever seat is free".
 *
 * This never touches the server and never affects the real player's own
 * view: their actual frame for this game-tick already finished rendering
 * before this runs (see LiveViewCaptureHandler), and we mount/render/
 * dismount synchronously within this one method call.
 *
 * Requires GameRenderer#renderLevel to be public — see
 * src/main/resources/META-INF/accesstransformer.cfg.
 */
public class PiPLiveFeed {

    @Nullable private TextureTarget target;
    private int texW = -1, texH = -1;
    private long lastCaptureTimeMs = 0;
    private static final long CAPTURE_INTERVAL_MS = 125; // ~8 refreshes/sec - plenty for a "monitor feed"

    /**
     * Renders one frame from {@code vehicle}'s turret seat viewpoint into
     * our off-screen texture. Call this once per screen render, BEFORE you
     * start drawing GuiGraphics widgets for that frame. Internally
     * throttled — actually mounting/dismounting the real player 60 times a
     * second turned out to be unstable, so this only does the expensive
     * mount+render+dismount cycle a few times a second; draw() always
     * shows whatever was captured most recently in between.
     */
    public void capture(VehicleEntity vehicle, int pixelWidth, int pixelHeight, float partialTick) {
        long now = System.currentTimeMillis();
        if (now - lastCaptureTimeMs < CAPTURE_INTERVAL_MS) return;
        lastCaptureTimeMs = now;

        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (mc.level == null || player == null) return;

        ensureSize(Math.max(2, pixelWidth), Math.max(2, pixelHeight));
        if (target == null) return;

        Entity previousCameraEntity = mc.getCameraEntity();
        RenderTarget previousTarget = mc.getMainRenderTarget();
        CameraType previousCameraType = mc.options.getCameraType();
        Function<Entity, Integer> previousIndexOverride = vehicle.entityIndexOverride;
        boolean mountedByUs = false;
        double prevX = player.getX(), prevY = player.getY(), prevZ = player.getZ();

        try {
            // First-person so SuperbWarfare's mixin takes the "in the seat"
            // branch rather than the third-person-chase-cam branch.
            mc.options.setCameraType(CameraType.FIRST_PERSON);

            if (player.getVehicle() == null) {
                int turretSeat = vehicle.getTurretControllerIndex();
                vehicle.entityIndexOverride = e -> e == player ? turretSeat : -1;
                player.startRiding(vehicle, true);
                mountedByUs = player.getVehicle() == vehicle;

                // Normally the passenger's position snaps to the vehicle
                // during the next entity tick - but we render immediately,
                // with no tick in between. If this vehicle's turret seat
                // has no fixed camera position configured, SuperbWarfare
                // falls back to the entity's OWN position/look direction,
                // which without this would still be wherever the real
                // player actually is standing, not the vehicle.
                if (mountedByUs) {
                    player.setPos(vehicle.getX(), vehicle.getY(), vehicle.getZ());
                }
            }

            mc.setCameraEntity(player);

            target.setClearColor(0f, 0f, 0f, 1f);
            target.clear(Minecraft.ON_OSX);
            target.bindWrite(true);

            mc.gameRenderer.renderLevel(partialTick, System.nanoTime(), new PoseStack());

            target.unbindWrite();
        } catch (Throwable e) {
            // Never let a bad frame here take down the tablet screen, but
            // DO log it - silently swallowing was making this impossible
            // to diagnose.
            com.erlis.remotefire.RemoteFire.LOGGER.error("[LiveView] capture() failed", e);
            target.unbindWrite();
        } finally {
            if (mountedByUs) {
                player.stopRiding();
                player.setPos(prevX, prevY, prevZ);
            }
            vehicle.entityIndexOverride = previousIndexOverride;
            previousTarget.bindWrite(true);
            mc.setCameraEntity(previousCameraEntity);
            mc.options.setCameraType(previousCameraType);
        }
    }

    /** Draws the most recently captured frame as a textured rectangle. */
    public void draw(GuiGraphics g, int x, int y, int w, int h) {
        if (target == null) return;

        // Flush whatever GuiGraphics has queued so our raw GL draw doesn't
        // land in the wrong order relative to fills/text around it.
        g.flush();

        RenderSystem.setShader(GameRenderer::getPositionTexShader);
        RenderSystem.setShaderTexture(0, target.getColorTextureId());
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();

        Matrix4f m = g.pose().last().pose();
        Tesselator tesselator = Tesselator.getInstance();
        BufferBuilder buf = tesselator.getBuilder();
        buf.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
        // Render targets are stored bottom-up, so the V coordinates are
        // flipped here rather than upside down on screen.
        buf.vertex(m, x,     y + h, 0).uv(0, 0).endVertex();
        buf.vertex(m, x + w, y + h, 0).uv(1, 0).endVertex();
        buf.vertex(m, x + w, y,     0).uv(1, 1).endVertex();
        buf.vertex(m, x,     y,     0).uv(0, 1).endVertex();
        tesselator.end();

        RenderSystem.disableBlend();
        g.flush();
    }

    private void ensureSize(int w, int h) {
        if (target != null && texW == w && texH == h) return;
        close();
        target = new TextureTarget(w, h, true, Minecraft.ON_OSX);
        texW = w;
        texH = h;
    }

    /** Call when the tablet screen closes so we don't leak a GL framebuffer. */
    public void close() {
        if (target != null) {
            target.destroyBuffers();
            target = null;
        }
    }
}
