package com.erlis.remotefire.client.screen;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import com.erlis.remotefire.item.RemoteTabletItem;
import com.erlis.remotefire.network.NetworkHandler;
import com.erlis.remotefire.network.LiveViewChunkPacket;
import com.erlis.remotefire.network.NudgeGunPacket;
import org.lwjgl.glfw.GLFW;

import javax.annotation.Nullable;
import java.util.UUID;

public class RemoteTabletScreen extends Screen {

    private final ItemStack tabletStack;

    private float altitude;
    private float speed;
    private double barrage_radius = 40.0;
    private int    barrage_rounds = 16;

    private static final float ALT_MIN    = 20.0f,  ALT_MAX    = 1000.0f;
    private static final float SPEED_MIN  = 0.2f,   SPEED_MAX  = 2.0f;
    private static final float ALT_STEP   = 10.0f;
    private static final float SPEED_STEP = 0.1f;

    private enum ScreenMode { MAIN_MENU, BARRAGE_MODE, DRONE_MODE, LIVE_VIEW }
    private ScreenMode currentMode = ScreenMode.MAIN_MENU;

    private int buttonWidth = 60, buttonHeight = 20;

    // ── Live View state ─────────────────────────────────────────────
    @Nullable private UUID liveViewVehicleUUID;
    @Nullable private Entity liveViewVehicle;
    private final com.erlis.remotefire.client.liveview.PiPLiveFeed liveFeed =
            new com.erlis.remotefire.client.liveview.PiPLiveFeed();
    private long lastNudgeUp, lastNudgeDown, lastNudgeLeft, lastNudgeRight;
    private long lastChunkKeepAlive = 0;
    private static final long CHUNK_KEEPALIVE_INTERVAL_MS = 2000;
    private static final long NUDGE_FLASH_MS = 150;
    private static final float COMPASS_HALF_RANGE = 60.0f; // degrees visible either side of center

    // Picture-in-picture window geometry (screen coords, centered).
    private static final int FEED_W = 220, FEED_H = 130, FEED_Y_OFFSET = -6;
    private static final int NUDGE_BTN = 16;

    private int feedX() { return width / 2 - FEED_W / 2; }
    private int feedY() { return height / 2 - FEED_H / 2 + FEED_Y_OFFSET; }

    /** Set while this screen is open AND on the LIVE_VIEW page; read by
     *  {@link com.erlis.remotefire.client.liveview.LiveViewCaptureHandler}
     *  so it knows whether/what to capture this frame, and from where. */
    @Nullable private static RemoteTabletScreen activeLiveViewScreen;

    @Nullable
    public static RemoteTabletScreen getActiveLiveViewScreen() {
        return activeLiveViewScreen;
    }

    /** Set to true the first time a capture throws — after that we stop
     *  trying every frame and just show "NO SIGNAL" instead of risking a
     *  repeat crash. Some environments (heavy shader packs, certain render
     *  mod combos) can't safely support a second world-render pass. */
    private static boolean liveFeedCaptureDisabled = false;

    public static void disableLiveFeedCapture() {
        liveFeedCaptureDisabled = true;
    }

    /** Called by LiveViewCaptureHandler right after the real world render,
     *  before Minecraft sets up the GUI's 2D projection — the only safe
     *  point to sneak in a second, off-screen world render. */
    public void captureLiveFeed(float partialTick) {
        if (liveFeedCaptureDisabled) return;
        refreshLiveViewVehicle();
        if (liveViewVehicle instanceof VehicleEntity vehicle && !vehicle.isRemoved()) {
            liveFeed.capture(vehicle, FEED_W * 2, FEED_H * 2, partialTick); // 2x for a crisper feed
        }
    }

    public RemoteTabletScreen(ItemStack stack) {
        super(Component.literal("Remote Tablet"));
        this.tabletStack = stack;

        CompoundTag tag = stack.getTag();
        if (tag != null) {
            this.altitude = tag.contains("SwarmAltitude") ? tag.getFloat("SwarmAltitude") : 80.0f;
            this.speed    = tag.contains("SwarmSpeed")    ? tag.getFloat("SwarmSpeed")    : 0.8f;
        } else {
            this.altitude = 80.0f;
            this.speed    = 0.8f;
        }
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partial) {
        if (currentMode != ScreenMode.LIVE_VIEW) {
            this.renderBackground(g);
        }
        switch (currentMode) {
            case MAIN_MENU    -> renderMainMenu(g, mouseX, mouseY);
            case BARRAGE_MODE -> renderBarrageScreen(g, mouseX, mouseY);
            case DRONE_MODE   -> renderDroneScreen(g, mouseX, mouseY);
            case LIVE_VIEW    -> renderLiveView(g, mouseX, mouseY);
        }
        super.render(g, mouseX, mouseY, partial);
    }

    private void renderMainMenu(GuiGraphics g, int mx, int my) {
        int cx = width / 2, cy = height / 2;

        g.drawCenteredString(font, "REMOTE COMMAND CENTER", cx, cy - 100, 0xFFFFFF);

        int bw = 160, bh = 40, bx = cx - bw / 2;
        drawBigButton(g, bx, cy - 50, bw, bh, "🎯 ARTILLERY BARRAGE", "Coordinate saturation fire",
            0xFFCC0000, 0xFFFF4444, mx, my);
        drawBigButton(g, bx, cy + 10, bw, bh, "🐝 DRONE SWARM", "Launch coordinated drones",
            0xFF0000CC, 0xFF4444FF, mx, my);

        UUID linked = tabletStack.getItem() instanceof RemoteTabletItem tablet
            ? tablet.getLinkedVehicleUUID(tabletStack) : null;

        if (linked != null) {
            drawActionButton(g, cx - 80, cy + 70, 160, 24, "\ud83c\udfa5 LIVE VIEW",
                0xFF663300, 0xFFCC6600, mx, my);
        }

        String linkStatus = linked != null
            ? "§aLinked vehicle: " + linked.toString().substring(0, 8) + "..."
            : "§7Right-click a vehicle with the tablet to link";
        g.drawCenteredString(font, linkStatus, cx, height - 30, 0xFFFFFF);
        g.drawString(font, "ESC to close", 8, height - 14, 0x666666);
    }

    private void renderBarrageScreen(GuiGraphics g, int mx, int my) {
        int cx = width / 2, cy = height / 2;
        g.drawCenteredString(font, "ARTILLERY BARRAGE SETUP", cx, cy - 100, 0xFF6600);

        g.drawString(font, "Barrage Radius:", cx - 80, cy - 50, 0x00FFFF);
        g.drawString(font, String.format("%.0f blocks", barrage_radius), cx + 40, cy - 50, 0x00FF00);
        drawProgressBar(g, cx - 80, cy - 30, 160, 10, (float)(barrage_radius / 100.0), 0xFFFF9900);
        drawButton(g, cx - 80, cy - 15, "↑", mx, my);
        drawButton(g, cx - 15, cy - 15, "↓", mx, my);

        g.drawString(font, "Rounds:", cx - 80, cy + 10, 0x00FFFF);
        g.drawString(font, String.valueOf(barrage_rounds), cx + 50, cy + 10, 0x00FF00);
        drawProgressBar(g, cx - 80, cy + 30, 160, 10, (float) barrage_rounds / 32.0f, 0xFFFF6600);
        drawButton(g, cx - 80, cy + 45, "↑", mx, my);
        drawButton(g, cx - 15, cy + 45, "↓", mx, my);

        drawActionButton(g, cx - 50, cy + 80, 100, 25, "FIRE BARRAGE", 0xFFCC5500, 0xFFFF6600, mx, my);
        drawActionButton(g, cx - 50, cy + 110, 100, 25, "◀ Back",      0xFF008800, 0xFF00AA00, mx, my);
    }

    private void renderDroneScreen(GuiGraphics g, int mx, int my) {
        int cx = width / 2, cy = height / 2;
        g.drawCenteredString(font, "DRONE SWARM CONTROL", cx, cy - 100, 0xFF00FF);

        g.drawString(font, "Altitude:", cx - 80, cy - 50, 0x00FFFF);
        g.drawString(font, String.format("%.0f / 1000 blocks", altitude), cx + 10, cy - 50, 0x00FF00);
        drawProgressBar(g, cx - 80, cy - 30, 160, 10, (altitude - ALT_MIN) / (ALT_MAX - ALT_MIN), 0xFF00FFFF);
        drawButton(g, cx - 80, cy - 15, "↑", mx, my);
        drawButton(g, cx - 15, cy - 15, "↓", mx, my);

        g.drawString(font, "Speed:", cx - 80, cy + 10, 0x00FFFF);
        g.drawString(font, String.format("%.1f", speed), cx + 10, cy + 10, 0x00FF00);
        drawProgressBar(g, cx - 80, cy + 30, 160, 10, (speed - SPEED_MIN) / (SPEED_MAX - SPEED_MIN), 0xFF00FF00);
        drawButton(g, cx - 80, cy + 45, "↑", mx, my);
        drawButton(g, cx - 15, cy + 45, "↓", mx, my);

        drawActionButton(g, cx - 50, cy + 80, 100, 25, "LAUNCH SWARM", 0xFF00CC00, 0xFF00FF00, mx, my);
        drawActionButton(g, cx - 50, cy + 110, 100, 25, "◀ Back",      0xFF008800, 0xFF00AA00, mx, my);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button != 0) return false;

        int cx = width / 2, cy = height / 2;

        if (currentMode == ScreenMode.MAIN_MENU) {
            int bw = 160, bh = 40, bx = cx - bw / 2;
            if (inBox(mx, my, bx, cy - 50, bw, bh)) { currentMode = ScreenMode.BARRAGE_MODE; return true; }
            if (inBox(mx, my, bx, cy + 10,  bw, bh)) { currentMode = ScreenMode.DRONE_MODE;   return true; }

            UUID linked = tabletStack.getItem() instanceof RemoteTabletItem tablet
                ? tablet.getLinkedVehicleUUID(tabletStack) : null;
            if (linked != null && inBox(mx, my, cx - 80, cy + 70, 160, 24)) {
                enterLiveView(linked);
                return true;
            }
        } else if (currentMode == ScreenMode.BARRAGE_MODE) {
            if (inBox(mx, my, cx - 80, cy - 15, buttonWidth, buttonHeight)) {
                barrage_radius = Math.min(100.0, barrage_radius + 5.0); return true; }
            if (inBox(mx, my, cx - 15, cy - 15, buttonWidth, buttonHeight)) {
                barrage_radius = Math.max(10.0, barrage_radius - 5.0);  return true; }
            if (inBox(mx, my, cx - 80, cy + 45, buttonWidth, buttonHeight)) {
                barrage_rounds = Math.min(32, barrage_rounds + 2); return true; }
            if (inBox(mx, my, cx - 15, cy + 45, buttonWidth, buttonHeight)) {
                barrage_rounds = Math.max(4, barrage_rounds - 2);  return true; }
            if (inBox(mx, my, cx - 50, cy + 80, 100, 25))  { doBarrage(); return true; }
            if (inBox(mx, my, cx - 50, cy + 110, 100, 25)) { currentMode = ScreenMode.MAIN_MENU; return true; }
        } else if (currentMode == ScreenMode.DRONE_MODE) {
            if (inBox(mx, my, cx - 80, cy - 15, buttonWidth, buttonHeight)) {
                altitude = Math.min(ALT_MAX, altitude + ALT_STEP); saveValues(); return true; }
            if (inBox(mx, my, cx - 15, cy - 15, buttonWidth, buttonHeight)) {
                altitude = Math.max(ALT_MIN, altitude - ALT_STEP); saveValues(); return true; }
            if (inBox(mx, my, cx - 80, cy + 45, buttonWidth, buttonHeight)) {
                speed = Math.min(SPEED_MAX, speed + SPEED_STEP); saveValues(); return true; }
            if (inBox(mx, my, cx - 15, cy + 45, buttonWidth, buttonHeight)) {
                speed = Math.max(SPEED_MIN, speed - SPEED_STEP); saveValues(); return true; }
            if (inBox(mx, my, cx - 50, cy + 80, 100, 25))  { doDroneSwarm(); return true; }
            if (inBox(mx, my, cx - 50, cy + 110, 100, 25)) { currentMode = ScreenMode.MAIN_MENU; return true; }
        } else if (currentMode == ScreenMode.LIVE_VIEW) {
            int fx = feedX(), fy = feedY();
            int fcx = fx + FEED_W / 2, fcy = fy + FEED_H / 2;
            int b = NUDGE_BTN;

            // The four limited-travel aim-trim buttons, sat just outside the
            // feed window on each edge — same nudge as the arrow keys.
            if (inBox(mx, my, fcx - b / 2, fy - b - 4, b, b))            { sendNudge(NudgeGunPacket.UP);    return true; }
            if (inBox(mx, my, fcx - b / 2, fy + FEED_H + 4, b, b))       { sendNudge(NudgeGunPacket.DOWN);  return true; }
            if (inBox(mx, my, fx - b - 4, fcy - b / 2, b, b))            { sendNudge(NudgeGunPacket.LEFT);  return true; }
            if (inBox(mx, my, fx + FEED_W + 4, fcy - b / 2, b, b))       { sendNudge(NudgeGunPacket.RIGHT); return true; }

            if (inBox(mx, my, cx - 50, fy + FEED_H + 30, 100, 14)) {
                exitLiveViewCamera();
                currentMode = ScreenMode.MAIN_MENU;
                return true;
            }
        }

        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double delta) {
        if (currentMode == ScreenMode.DRONE_MODE) {
            if (my < height / 2.0) altitude = Math.max(ALT_MIN, Math.min(ALT_MAX, altitude + (float)delta * ALT_STEP));
            else                   speed    = Math.max(SPEED_MIN, Math.min(SPEED_MAX, speed + (float)delta * SPEED_STEP));
            saveValues();
        } else if (currentMode == ScreenMode.BARRAGE_MODE) {
            if (my < height / 2.0) barrage_radius = Math.max(10.0, Math.min(100.0, barrage_radius + delta * 5.0));
            else                   barrage_rounds  = (int) Math.max(4, Math.min(32, barrage_rounds + delta * 2));
        }
        return true;
    }

    private void doBarrage() {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player == null) return;
        NetworkHandler.INSTANCE.sendToServer(
            new com.erlis.remotefire.network.BarragePacket(barrage_radius, barrage_rounds));
        this.onClose();
    }

    private void doDroneSwarm() {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player == null) return;
        saveValues();
        mc.player.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
        this.onClose();
    }

    // ── Live View ────────────────────────────────────────────────────

    private void enterLiveView(UUID vehicleUUID) {
        this.liveViewVehicleUUID = vehicleUUID;
        this.liveViewVehicle = null;
        this.currentMode = ScreenMode.LIVE_VIEW;
    }

    private void refreshLiveViewVehicle() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || liveViewVehicleUUID == null) {
            liveViewVehicle = null;
            return;
        }
        if (liveViewVehicle != null && !liveViewVehicle.isRemoved()) return;
        liveViewVehicle = mc.level.getEntities(mc.player, mc.player.getBoundingBox().inflate(256),
                        e -> e.getUUID().equals(liveViewVehicleUUID))
                .stream().findFirst().orElse(null);
    }

    /** No longer swaps the real game camera — kept as a no-op-safe hook so
     *  callers (onClose, ESC) always have something safe to invoke. Actual
     *  camera swapping now happens only very briefly, off-screen, inside
     *  {@link com.erlis.remotefire.client.liveview.PiPLiveFeed#capture}. */
    private void exitLiveViewCamera() {
        if (activeLiveViewScreen == this) {
            activeLiveViewScreen = null;
        }
        liveFeed.close();
    }

    private void renderLiveView(GuiGraphics g, int mx, int my) {
        refreshLiveViewVehicle();
        activeLiveViewScreen = this; // tells LiveViewCaptureHandler to capture this frame

        long now = System.currentTimeMillis();
        if (now - lastChunkKeepAlive > CHUNK_KEEPALIVE_INTERVAL_MS) {
            lastChunkKeepAlive = now;
            NetworkHandler.INSTANCE.sendToServer(new LiveViewChunkPacket());
        }

        // Player's own first-person view stays as the background, same as
        // every other tablet screen — we are NOT touching the real camera.
        this.renderBackground(g);

        int cx = width / 2;
        int fx = feedX(), fy = feedY();
        int fcx = fx + FEED_W / 2, fcy = fy + FEED_H / 2;

        g.drawCenteredString(font, "LIVE VIEW", cx, fy - 34, 0xFFCC6600);

        if (!(liveViewVehicle instanceof VehicleEntity vehicle) || vehicle.isRemoved()) {
            // Bezel with no signal.
            g.fill(fx - 3, fy - 3, fx + FEED_W + 3, fy + FEED_H + 3, 0xFF222222);
            g.fill(fx, fy, fx + FEED_W, fy + FEED_H, 0xFF000000);
            g.drawCenteredString(font, "\u25a0 NO SIGNAL \u25a0", fcx, fcy - 4, 0xFFFF5555);
            g.drawCenteredString(font, "searching\u2026", fcx, fcy + 8, 0xFFAA5555);
        } else if (liveFeedCaptureDisabled) {
            g.fill(fx - 3, fy - 3, fx + FEED_W + 3, fy + FEED_H + 3, 0xFF222222);
            g.fill(fx, fy, fx + FEED_W, fy + FEED_H, 0xFF000000);
            g.drawCenteredString(font, "\u25a0 FEED UNAVAILABLE \u25a0", fcx, fcy - 4, 0xFFFF5555);
            g.drawCenteredString(font, "check logs for details", fcx, fcy + 8, 0xFFAA5555);
            drawReticle(g, fcx, fcy);
            drawFeedTrimButtons(g, mx, my);
        } else {
            // The feed texture was already captured this frame by
            // LiveViewCaptureHandler (via RenderLevelStageEvent.AFTER_LEVEL) —
            // here we just draw the resulting texture.
            g.fill(fx - 3, fy - 3, fx + FEED_W + 3, fy + FEED_H + 3, 0xFF222222); // bezel
            liveFeed.draw(g, fx, fy, FEED_W, FEED_H);
            drawFeedOverlayEffect(g, fx, fy, FEED_W, FEED_H);

            // Gunsight HUD, drawn ON the feed window (not full screen).
            drawCompass(g, fcx, fy + 14, vehicle, FEED_W / 2 - 12);
            drawElevationGauge(g, fx + FEED_W - 12, fcy, vehicle, 60, 6);
            drawReticle(g, fcx, fcy);
            drawFeedTrimButtons(g, mx, my);
        }

        g.drawCenteredString(font, "Arrows/buttons to trim \u00b7 ESC to exit", cx, fy + FEED_H + 44, 0xFFAAAAAA);
        drawActionButton(g, cx - 50, fy + FEED_H + 30, 100, 14, "\u25c0 Back", 0xFF008800, 0xFF00AA00, mx, my);
    }

    /** Horizontal sliding compass strip — shows N/E/S/W near the current heading. */
    private void drawCompass(GuiGraphics g, int centerX, int y, VehicleEntity vehicle, int halfWidth) {
        float heading = wrap360(vehicle.getYRot() + vehicle.getTurretYRot());

        g.fill(centerX - halfWidth, y - 8, centerX + halfWidth, y + 8, 0xAA111111);

        for (int bearing = 0; bearing < 360; bearing += 15) {
            float delta = Mth.wrapDegrees(bearing - heading);
            if (Math.abs(delta) > COMPASS_HALF_RANGE) continue;
            int x = centerX + (int) (delta / COMPASS_HALF_RANGE * halfWidth);

            String label = switch (bearing) {
                case 0   -> "N";
                case 90  -> "E";
                case 180 -> "S";
                case 270 -> "W";
                default  -> null;
            };
            if (label != null) {
                g.drawCenteredString(font, label, x, y - 6, 0xFFFFFF00);
            } else {
                g.fill(x, y - 1, x + 1, y + 1, 0xFF888888);
            }
        }

        // Fixed center pointer + numeric readout
        g.fill(centerX - 1, y - 10, centerX + 1, y + 10, 0xFF00FF00);
        g.drawCenteredString(font, String.format("%03.0f\u00b0", heading), centerX, y + 14, 0xFF00FF00);
    }

    /** Vertical gauge showing current barrel elevation between its min/max pitch. */
    private void drawElevationGauge(GuiGraphics g, int x, int centerY, VehicleEntity vehicle, int barH, int barW) {
        int top = centerY - barH / 2;

        float raw = vehicle.getTurretXRot();
        float min = -vehicle.getTurretMaxPitch();
        float max = -vehicle.getTurretMinPitch();
        float t = max > min ? Mth.clamp((raw - min) / (max - min), 0f, 1f) : 0.5f;

        g.fill(x, top, x + barW, top + barH, 0xAA111111);
        int markerY = top + barH - (int) (t * barH);
        g.fill(x - 3, markerY - 1, x + barW + 3, markerY + 1, 0xFF00FFFF);

        g.drawCenteredString(font, "ELEV", x + barW / 2, top - 12, 0xFF999999);
        g.drawCenteredString(font, String.format("%.0f\u00b0", -raw), x + barW / 2, top + barH + 4, 0xFF00FFFF);
    }

    private void drawReticle(GuiGraphics g, int cx, int cy) {
        g.fill(cx - 10, cy, cx - 3, cy + 1, 0xFF00FF00);
        g.fill(cx + 3, cy, cx + 10, cy + 1, 0xFF00FF00);
        g.fill(cx, cy - 10, cx + 1, cy - 3, 0xFF00FF00);
        g.fill(cx, cy + 3, cx + 1, cy + 10, 0xFF00FF00);
    }

    /** The four clickable trim buttons sitting just outside the feed window's
     *  edges — very limited, fixed-step aim correction, not free-look. */
    private void drawFeedTrimButtons(GuiGraphics g, int mx, int my) {
        int fx = feedX(), fy = feedY();
        int fcx = fx + FEED_W / 2, fcy = fy + FEED_H / 2;
        int b = NUDGE_BTN;
        long now = System.currentTimeMillis();

        drawTrimButton(g, fcx - b / 2, fy - b - 4, b, "\u25b2", now - lastNudgeUp < NUDGE_FLASH_MS, mx, my);
        drawTrimButton(g, fcx - b / 2, fy + FEED_H + 4, b, "\u25bc", now - lastNudgeDown < NUDGE_FLASH_MS, mx, my);
        drawTrimButton(g, fx - b - 4, fcy - b / 2, b, "\u25c4", now - lastNudgeLeft < NUDGE_FLASH_MS, mx, my);
        drawTrimButton(g, fx + FEED_W + 4, fcy - b / 2, b, "\u25ba", now - lastNudgeRight < NUDGE_FLASH_MS, mx, my);
    }

    private void drawTrimButton(GuiGraphics g, int x, int y, int size, String symbol, boolean lit, int mx, int my) {
        boolean hov = inBox(mx, my, x, y, size, size);
        g.fill(x, y, x + size, y + size, hov || lit ? 0xFFCC6600 : 0xFF333333);
        g.drawCenteredString(font, symbol, x + size / 2, y + (size - 8) / 2, 0xFFFFFFFF);
    }

    /** Faint scanlines + edge vignette + a slight green tint, so the feed
     *  window reads as "camera monitor" rather than just a floating 3D view. */
    private void drawFeedOverlayEffect(GuiGraphics g, int x, int y, int w, int h) {
        for (int ly = y; ly < y + h; ly += 3) {
            g.fill(x, ly, x + w, ly + 1, 0x22000000);
        }
        int vig = 14;
        for (int i = 0; i < vig; i++) {
            int color = ((vig - i) * 140 / vig) << 24;
            g.fill(x, y + i, x + w, y + i + 1, color);           // top
            g.fill(x, y + h - i - 1, x + w, y + h - i, color);   // bottom
            g.fill(x + i, y, x + i + 1, y + h, color);           // left
            g.fill(x + w - i - 1, y, x + w - i, y + h, color);   // right
        }
        g.fill(x, y, x + w, y + h, 0x1400FF66);
    }

    private void sendNudge(byte direction) {
        NetworkHandler.INSTANCE.sendToServer(new NudgeGunPacket(direction));
        long now = System.currentTimeMillis();
        switch (direction) {
            case NudgeGunPacket.UP    -> lastNudgeUp = now;
            case NudgeGunPacket.DOWN  -> lastNudgeDown = now;
            case NudgeGunPacket.LEFT  -> lastNudgeLeft = now;
            case NudgeGunPacket.RIGHT -> lastNudgeRight = now;
            default -> {}
        }
    }

    private static float wrap360(float degrees) {
        float d = degrees % 360.0f;
        return d < 0 ? d + 360.0f : d;
    }

    /**
     * Direct key capture — this is why the arrows now actually work: the
     * Screen itself owns the keystroke while Live View is open, instead of
     * going through a global KeyMapping that competes with GUI focus.
     */
    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (currentMode == ScreenMode.LIVE_VIEW) {
            if (keyCode == GLFW.GLFW_KEY_UP)    { sendNudge(NudgeGunPacket.UP);    return true; }
            if (keyCode == GLFW.GLFW_KEY_DOWN)  { sendNudge(NudgeGunPacket.DOWN);  return true; }
            if (keyCode == GLFW.GLFW_KEY_LEFT)  { sendNudge(NudgeGunPacket.LEFT);  return true; }
            if (keyCode == GLFW.GLFW_KEY_RIGHT) { sendNudge(NudgeGunPacket.RIGHT); return true; }
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                exitLiveViewCamera();
                currentMode = ScreenMode.MAIN_MENU;
                return true;
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    /** Belt-and-suspenders: whatever closes this screen — ESC from the main
     *  menu, inventory key, disconnect — the player's own camera must come back. */
    @Override
    public void onClose() {
        exitLiveViewCamera();
        super.onClose();
    }

    private void saveValues() {
        CompoundTag tag = tabletStack.getOrCreateTag();
        tag.putFloat("SwarmAltitude", altitude);
        tag.putFloat("SwarmSpeed", speed);
        tabletStack.setTag(tag);
    }

    private boolean inBox(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private void drawBigButton(GuiGraphics g, int x, int y, int w, int h,
                                String line1, String line2,
                                int color, int hoverColor, int mx, int my) {
        boolean hov = inBox(mx, my, x, y, w, h);
        g.fill(x, y, x + w, y + h, hov ? hoverColor : color);
        g.drawCenteredString(font, line1, x + w / 2, y + 8,  0xFFFFFF);
        g.drawCenteredString(font, line2, x + w / 2, y + 22, 0xCCCCCC);
    }

    private void drawActionButton(GuiGraphics g, int x, int y, int w, int h,
                                   String label, int color, int hoverColor, int mx, int my) {
        boolean hov = inBox(mx, my, x, y, w, h);
        g.fill(x, y, x + w, y + h, hov ? hoverColor : color);
        g.drawCenteredString(font, label, x + w / 2, y + (h - 8) / 2, 0xFFFFFF);
    }

    private void drawButton(GuiGraphics g, int x, int y, String label, int mx, int my) {
        boolean hov = inBox(mx, my, x, y, buttonWidth, buttonHeight);
        g.fill(x, y, x + buttonWidth, y + buttonHeight, hov ? 0xFF00FF00 : 0xFF00CCFF);
        g.drawCenteredString(font, label, x + buttonWidth / 2, y + (buttonHeight - 8) / 2, 0x000000);
    }

    private void drawProgressBar(GuiGraphics g, int x, int y, int w, int h, float t, int fillColor) {
        t = Math.max(0.0f, Math.min(1.0f, t));
        g.fill(x, y, x + w, y + h, 0xFF444444);
        g.fill(x, y, x + (int)(w * t), y + h, fillColor);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
