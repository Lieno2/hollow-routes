package dev.hollowroutes;

import dev.hollowroutes.OptionsScreen.Action;
import dev.hollowroutes.OptionsScreen.Header;
import dev.hollowroutes.OptionsScreen.Num;
import dev.hollowroutes.OptionsScreen.Text;
import dev.hollowroutes.OptionsScreen.Toggle;
import dev.hollowroutes.anchor.AnchorService;
import dev.hollowroutes.hud.SessionStats;
import dev.hollowroutes.smart.SmartRouting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/** The settings pages for smart routing, the anchor finder and the HUD. */
public final class FeatureScreens {
	private FeatureScreens() {}

	private static Settings s() {
		return Settings.get();
	}

	public static Screen smart(Screen parent) {
		return new OptionsScreen(parent, "Hollow Routes — Smart routing", () -> {
			double l = SmartRouting.learnedSeconds();
			return "§7Mob: §e" + s().autoMob + "§7 (set in Auto mode)" + (l > 0 ? String.format("  §7learned respawn §f%.0fs", l) : "");
		}, List.of(
			new Header("Kills"),
			new Toggle("Advance on kill", "Go to the next waypoint as soon as the mob on the current one dies.",
				() -> s().advanceOnKill, v -> s().advanceOnKill = v),
			new Num("Kill radius", "How close to the waypoint the mob has to die (and stand, for Wait for kill).",
				1, 8, 0.5, () -> s().killRadius, v -> s().killRadius = v, "b"),
			new Toggle("Wait for kill", "Walking onto a waypoint doesn't advance while its mob is still alive — kill it first.",
				() -> s().waitForKill, v -> s().waitForKill = v),

			new Header("Other players"),
			new Toggle("Skip occupied", "Skip the current waypoint when another real player is standing on it (NPCs are ignored).",
				() -> s().skipOccupied, v -> s().skipOccupied = v),
			new Num("Occupied radius", "How close the other player has to be.", 1, 10, 0.5,
				() -> s().occupiedRadius, v -> s().occupiedRadius = v, "b"),
			new Num("Occupied for", "How long they have to stay before the waypoint is skipped.", 0, 10, 0.5,
				() -> s().occupiedSeconds, v -> s().occupiedSeconds = v, "s"),

			new Header("Respawn timers"),
			new Toggle("Smart order", "Pick the next waypoint by distance + respawn timers instead of the fixed order: "
				+ "go where a mob is up (or will be by the time you arrive).", () -> s().smartOrder, v -> s().smartOrder = v),
			new Toggle("Show timers", "Countdown on waypoints whose mob was killed and is respawning.",
				() -> s().showTimers, v -> s().showTimers = v),
			new Toggle("Learn respawn", "Measure respawn times (kill → next spawn at the same waypoint) and use them.",
				() -> s().respawnLearn, v -> s().respawnLearn = v),
			new Num("Default respawn", "Respawn time to assume until one is learned.", 5, 300, 5,
				() -> s().respawnDefault, v -> s().respawnDefault = v, "s"),
			new Num("Wait weight", "Smart order: how much waiting for a respawn counts against a waypoint, compared to walking.",
				0, 10, 0.5, () -> s().waitWeight, v -> s().waitWeight = v, "×"),
			new Num("Travel speed", "Your speed for smart order estimates (walking ≈ 4.3, sprinting ≈ 5.6, with speed buffs more).",
				1, 20, 0.5, () -> s().walkSpeed, v -> s().walkSpeed = v, " b/s"),

			new Header("Display & detection"),
			new Toggle("Walking path", "Draw the real walking path (pathfinding) from you to the current waypoint.",
				() -> s().showWalkPath, v -> s().showWalkPath = v),
			new Toggle("Armor-stand mobs", "Also track mobs that are only an armor stand (e.g. fishing hotspots).",
				() -> s().trackArmorStands, v -> s().trackArmorStands = v)
		));
	}

	public static Screen anchor(Screen parent) {
		return new OptionsScreen(parent, "Hollow Routes — Anchor finder", () -> {
			if (AnchorService.searching()) return String.format("§7Searching… §f%.0f%%", AnchorService.progress() * 100);
			String target = s().anchorAutoRoute.isBlank() ? s().lastRoute : s().anchorAutoRoute;
			return "§7Auto-place: §b" + (target.isBlank() ? "—" : target) + (s().anchorAutoFind ? "" : " §c(off)");
		}, List.of(
			new Header("Automatic placement in new lobbies"),
			new Toggle("Auto find", "In a new lobby, look for the route's anchor (a fingerprint of the blocks around it) "
				+ "and place the route automatically, with the right rotation.", () -> s().anchorAutoFind, v -> s().anchorAutoFind = v),
			new Num("Match needed", "How much of the fingerprint has to match. Lower it if blocks near the anchor change; raise it on false matches.",
				50, 100, 1, () -> s().anchorThreshold * 100, v -> s().anchorThreshold = v / 100.0, "%"),
			new Num("Search radius", "How far around you to search, in chunks.", 1, 16, 1,
				() -> s().anchorSearchChunks, v -> s().anchorSearchChunks = (int) v, " ch"),
			new Num("Retry every", "Keeps searching until found, as chunks load around you.", 2, 60, 1,
				() -> s().anchorRescanSeconds, v -> s().anchorRescanSeconds = v, "s"),
			new Num("Fingerprint size", "Half-size of the block cube saved around the anchor (3 = 7×7×7). Bigger = fewer false matches. "
				+ "Applies to fingerprints captured from now on.", 2, 5, 1, () -> s().fingerprintRadius, v -> s().fingerprintRadius = (int) v, ""),
			new Text("Route to auto-place (empty = last loaded)", "Which route to look for in new lobbies. Leave empty to use the last route you loaded.",
				() -> s().anchorAutoRoute, v -> s().anchorAutoRoute = v.trim()),

			new Header("Now"),
			new Action("Capture fingerprint", "Save the blocks around the loaded route's anchor (stand in the right lobby with the route loaded).",
				() -> say(AnchorService.captureActive(Minecraft.getInstance()))),
			new Action("Find anchor now", "Search for the anchor of the loaded / last route right now.", () -> say(AnchorService.findDefault(Minecraft.getInstance())))
		));
	}

	public static Screen hud(Screen parent) {
		return new OptionsScreen(parent, "Hollow Routes — HUD & keys",
			() -> "§7Keybinds: Options → Controls → Key Binds → §fHollow Routes", List.of(
			new Header("Stats HUD"),
			new Toggle("HUD", "Small panel with route progress, lap times, kills/hour and drops.",
				() -> s().hudEnabled, v -> s().hudEnabled = v),
			new Toggle("Only with route", "Only show the HUD while a route is loaded / auto mode is running.",
				() -> s().hudOnlyWithRoute, v -> s().hudOnlyWithRoute = v),
			new Toggle("Drops", "Count RARE DROP! messages and list the top drops.",
				() -> s().hudShowDrops, v -> s().hudShowDrops = v),
			new Num("Position X", "Horizontal position (% of the screen).", 0, 100, 1, () -> s().hudX, v -> s().hudX = v, "%"),
			new Num("Position Y", "Vertical position (% of the screen).", 0, 100, 1, () -> s().hudY, v -> s().hudY = v, "%"),
			new Action("Reset stats", "Reset kills, drops and lap times.", SessionStats::reset)
		));
	}

	private static void say(String message) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player != null) mc.player.sendSystemMessage(Component.literal("§3[HR] §r" + message));
	}
}
