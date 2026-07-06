package com.erlis.remotefire.client.liveview;

import com.erlis.remotefire.RemoteFire;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.client.gui.overlay.IGuiOverlay;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = RemoteFire.MODID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public class LiveViewOverlay {

    private static final long FLASH_MS = 150;
    private static final int COLOR_DIM = 0x99AAAAAA;
    private static final int COLOR_LIT = 0xFFFFAA00;

    public static final IGuiOverlay HUD = (gui, guiGraphics, partialTick, width, height) ->
            render(guiGraphics, width, height);

    @SubscribeEvent
    public static void register(RegisterGuiOverlaysEvent event) {
        event.registerAboveAll("remotefire_live_view", HUD);
    }

    private static void render(GuiGraphics g, int width, int height) {
        if (!LiveViewManager.isActive()) return;

        long now = System.currentTimeMillis();
        int cx = width / 2, cy = height / 2;
        var font = Minecraft.getInstance().font;

        drawArrow(g, cx, 12, "\u25b2", now - LiveViewManager.lastNudgeUp < FLASH_MS);
        drawArrow(g, cx, height - 22, "\u25bc", now - LiveViewManager.lastNudgeDown < FLASH_MS);
        drawArrow(g, 16, cy, "\u25c4", now - LiveViewManager.lastNudgeLeft < FLASH_MS);
        drawArrow(g, width - 16, cy, "\u25ba", now - LiveViewManager.lastNudgeRight < FLASH_MS);

        g.drawCenteredString(font, "LIVE VIEW \u2014 arrows to trim, U to exit",
                cx, height - 40, 0xFFFFFF);
    }

    private static void drawArrow(GuiGraphics g, int x, int y, String symbol, boolean lit) {
        var font = Minecraft.getInstance().font;
        g.drawCenteredString(font, symbol, x, y, lit ? COLOR_LIT : COLOR_DIM);
    }
}
