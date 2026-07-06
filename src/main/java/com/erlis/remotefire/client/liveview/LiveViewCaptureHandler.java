package com.erlis.remotefire.client.liveview;

import com.erlis.remotefire.RemoteFire;
import com.erlis.remotefire.client.screen.RemoteTabletScreen;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Captures the Live View picture-in-picture feed at the ONE safe point in
 * the frame: right after the real world finishes rendering, but before
 * Minecraft sets up the 2D/orthographic projection it needs for GUI.
 *
 * We used to trigger the capture from inside Screen#render, but that runs
 * AFTER the GUI projection is already active — calling GameRenderer#renderLevel
 * again at that point overwrites the projection matrix with the vehicle's 3D
 * perspective and never puts it back, which is what was warping/shifting the
 * whole tablet UI. Hooking AFTER_LEVEL instead means our extra render pass
 * finishes before Minecraft (correctly) sets up the GUI projection itself, so
 * nothing needs to be manually restored.
 */
@Mod.EventBusSubscriber(modid = RemoteFire.MODID, value = Dist.CLIENT)
public class LiveViewCaptureHandler {

    // Guards against re-entrancy: our own capture() call below invokes
    // GameRenderer#renderLevel a second time, and THAT call fires
    // RenderLevelStageEvent (including AFTER_LEVEL) all over again as a
    // normal side effect of rendering a level. Without this flag, our own
    // handler would trigger itself recursively every time it runs.
    private static boolean capturing = false;

    @SubscribeEvent
    public static void onAfterLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) return;
        if (capturing) return;

        RemoteTabletScreen screen = RemoteTabletScreen.getActiveLiveViewScreen();
        if (screen == null) return;

        // Never let anything here escape into Forge's event bus — on some
        // heavily-modded setups, an uncaught exception at this exact hook
        // point can trigger unrelated crashes elsewhere in the logging
        // pipeline. Worst case here should be "feed freezes", never "game
        // crashes".
        capturing = true;
        try {
            screen.captureLiveFeed(event.getPartialTick());
        } catch (Throwable t) {
            RemoteFire.LOGGER.error("Live View feed capture failed, disabling for this session", t);
            RemoteTabletScreen.disableLiveFeedCapture();
        } finally {
            capturing = false;
        }
    }
}
