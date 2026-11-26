package dev.hollowroutes;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientEntityEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import dev.hollowroutes.auto.AutoMode;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class HollowRoutes implements ClientModInitializer {
	public static final Logger LOGGER = LoggerFactory.getLogger("hollowroutes");

	/** True when OneConfig is installed and our config page registered fine. */
	public static boolean oneConfig;

	private static Screen pendingScreen;

	@Override
	public void onInitializeClient() {
		Settings.load();

		if (FabricLoader.getInstance().isModLoaded("oneconfig")) {
			// OneConfigBridge is only touched when OneConfig is present, so its classes never load otherwise.
			oneConfig = OneConfigBridge.init();
		}

		ClientCommandRegistrationCallback.EVENT.register((dispatcher, ctx) -> RouteCommands.register(dispatcher));
		ClientTickEvents.END_CLIENT_TICK.register(HollowRoutes::tick);
		ClientEntityEvents.ENTITY_LOAD.register(dev.hollowroutes.mobs.MobTracker::onLoad);
		ClientEntityEvents.ENTITY_UNLOAD.register(dev.hollowroutes.mobs.MobTracker::onUnload);
		AutoMode.init();
		dev.hollowroutes.smart.SmartRouting.init();
		dev.hollowroutes.hud.SessionStats.init();
		dev.hollowroutes.hud.StatsHud.init();
		Keys.init();
	}

	private static void tick(Minecraft mc) {
		if (pendingScreen != null) {
			// opened a tick later so the chat screen closing after a command doesn't immediately close it
			mc.gui.setScreen(pendingScreen);
			pendingScreen = null;
		}
		if (oneConfig && OneConfigBridge.pull()) onSettingsChanged();
		dev.hollowroutes.mobs.MobTracker.tick(mc);
		Keys.tick(mc);
		dev.hollowroutes.anchor.AnchorService.tick(mc);
		AutoMode.tick(mc);
		dev.hollowroutes.smart.SmartRouting.tick(mc);
		RouteState.tick(mc);
		updatePathPreview(mc);
		WaypointRenderer.tick(mc);
	}

	private static void updatePathPreview(Minecraft mc) {
		Settings cfg = Settings.get();
		RouteState.Wp cur = RouteState.current();
		boolean want = cfg.showWalkPath && cur != null && !RouteState.paused && cfg.mode == Settings.MODE_STEPS && mc.player != null;
		dev.hollowroutes.auto.PathPreview.tick(mc.level, mc.player == null ? null : mc.player.blockPosition(), want ? cur.pos() : null, 3_000_000L);
	}

	public static void openScreenNextTick(Screen screen) {
		pendingScreen = screen;
	}

	/** Re-apply settings that affect the loaded route or which commands are available. */
	public static void onSettingsChanged() {
		RouteState.rebuild();
		RouteState.refreshCommands();
	}
}
