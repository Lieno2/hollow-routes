package dev.hollowroutes.anchor;

import dev.hollowroutes.HollowRoutes;
import dev.hollowroutes.Route;
import dev.hollowroutes.RouteState;
import dev.hollowroutes.Settings;
import dev.hollowroutes.auto.AutoMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Captures anchor fingerprints and places routes automatically:
 * in a new lobby it keeps looking for the auto-route's anchor (every few seconds,
 * as chunks load) until it's found, then loads the route there with the right rotation.
 */
public final class AnchorService {
	private static ClientLevel level;
	private static long ticks, nextScan;
	private static boolean placedThisLevel;
	private static AnchorFinder job;
	private static Route jobRoute;
	private static boolean jobManual;

	private AnchorService() {}

	// ---------------------------------------------------------------- capture

	public static Fingerprint capture(ClientLevel lvl, BlockPos anchor, int rotation) {
		return Fingerprint.capture((x, y, z) -> {
			BlockPos p = new BlockPos(x, y, z);
			if (!lvl.hasChunkAt(p)) return null;
			BlockState s = lvl.getBlockState(p);
			return s.isAir() ? Fingerprint.AIR : BuiltInRegistries.BLOCK.getKey(s.getBlock()).toString();
		}, anchor.getX(), anchor.getY(), anchor.getZ(), rotation, Settings.get().fingerprintRadius);
	}

	/** Capture the loaded route's anchor fingerprint and save it. Returns a chat message. */
	public static String captureActive(Minecraft mc) {
		if (!RouteState.hasRoute()) return "§cLoad the route first (stand on its anchor, /hr load <name>).";
		Route r = RouteState.active;
		if (r.absolute) return "§c'" + r.name + "' is a static route; it doesn't need an anchor.";
		Fingerprint fp = capture(mc.level, RouteState.anchor, RouteState.rotation);
		if (fp == null) return "§cCouldn't read the blocks around the anchor (not loaded, or only air).";
		r.fingerprint = fp;
		try {
			r.save();
		} catch (Exception e) {
			return "§cCould not save: " + e.getMessage();
		}
		return "Saved the anchor fingerprint of §b" + r.name + "§r (" + fp.solidCells() + " blocks, key §e"
			+ fp.keyBlockId().replace("minecraft:", "") + "§r). It can now be found automatically in new lobbies.";
	}

	/** Search for the loaded / last route's anchor now. Returns a chat message. */
	public static String findDefault(Minecraft mc) {
		String name = RouteState.hasRoute() ? RouteState.active.name
			: !Settings.get().anchorAutoRoute.isBlank() ? Settings.get().anchorAutoRoute : Settings.get().lastRoute;
		if (name == null || name.isBlank()) return "§cNo route yet — load one once first.";
		if (RouteState.isRecording() || AutoMode.isActive()) return "§cBusy recording / in auto mode.";
		try {
			Route r = Route.load(name);
			if (r == null) return "§cNo route named '" + name + "'.";
			String e = findNow(mc, r);
			if (e != null) return "§c" + e;
			if (RouteState.hasRoute() && RouteState.active.name.equals(name)) RouteState.stop();
			return "Searching nearby chunks for the anchor of §b" + name + "§r…";
		} catch (Exception e) {
			return "§cCould not read route: " + e.getMessage();
		}
	}

	// ---------------------------------------------------------------- searching

	/** Manual search (/hr anchor find). Returns an error message or null if started. */
	public static String findNow(Minecraft mc, Route route) {
		if (route.absolute) return "'" + route.name + "' is a static route; it doesn't need an anchor.";
		if (route.fingerprint == null) return "'" + route.name + "' has no anchor fingerprint yet. Load it on its anchor and run /hr anchor capture.";
		startJob(mc, route, true);
		return null;
	}

	public static boolean searching() {
		return job != null;
	}

	public static float progress() {
		return job == null ? 0 : job.progress();
	}

	public static void tick(Minecraft mc) {
		ticks++;
		if (mc.level == null || mc.player == null) return;
		if (mc.level != level) {
			level = mc.level;
			placedThisLevel = false;
			job = null;
			nextScan = ticks + 60; // give chunks a moment to arrive
		}

		if (job != null) {
			if (job.step(4_000_000L)) finishJob(mc);
			return;
		}

		Settings cfg = Settings.get();
		if (!cfg.anchorAutoFind || placedThisLevel || ticks < nextScan) return;
		if (RouteState.hasRoute() || RouteState.isRecording() || AutoMode.isActive()) return;
		Route r = autoRoute();
		if (r == null) {
			nextScan = ticks + 20L * 30;
			return;
		}
		startJob(mc, r, false);
	}

	private static Route autoRoute() {
		Settings cfg = Settings.get();
		String name = !cfg.anchorAutoRoute.isBlank() ? cfg.anchorAutoRoute.trim() : cfg.lastRoute;
		if (name == null || name.isBlank()) return null;
		try {
			Route r = Route.load(name);
			return r != null && !r.absolute && r.fingerprint != null && !r.points.isEmpty() ? r : null;
		} catch (Exception e) {
			return null;
		}
	}

	private static void startJob(Minecraft mc, Route route, boolean manual) {
		Settings cfg = Settings.get();
		job = new AnchorFinder(mc.level, route.fingerprint, mc.player.blockPosition(), cfg.anchorSearchChunks, cfg.anchorThreshold);
		jobRoute = route;
		jobManual = manual;
	}

	private static void finishJob(Minecraft mc) {
		AnchorFinder.Result res = job.result();
		Route route = jobRoute;
		boolean manual = jobManual;
		job = null;
		Settings cfg = Settings.get();
		nextScan = ticks + (long) (cfg.anchorRescanSeconds * 20);

		if (res == null || res.score() < cfg.anchorThreshold) {
			if (manual) {
				msg(mc, "§eAnchor for §b" + route.name + "§e not found"
					+ (res == null ? " (no '" + route.fingerprint.keyBlockId() + "' nearby)." : String.format(" (best match %.0f%%, need %.0f%%).", res.score() * 100, cfg.anchorThreshold * 100))
					+ " Get closer to the structure, or lower the match threshold.");
			}
			return;
		}
		if (RouteState.isRecording() || AutoMode.isActive()) return;
		placedThisLevel = true;
		RouteState.start(route, res.anchor(), res.rotation(), mc.level);
		boolean ambiguous = res.secondBest() > 0 && res.score() - res.secondBest() < 0.03;
		msg(mc, String.format("§aFound the anchor for §b%s§a (%.0f%% match%s) at %d %d %d — route placed.%s",
			route.name, res.score() * 100, res.rotation() != 0 ? ", rotated " + res.rotation() + "°" : "",
			res.anchor().getX(), res.anchor().getY(), res.anchor().getZ(),
			ambiguous ? " §e(another spot matched almost as well — check it's the right one, or raise the fingerprint size)" : ""));
	}

	private static void msg(Minecraft mc, String s) {
		if (mc.player != null) mc.player.sendSystemMessage(Component.literal("§3[HR] §r" + s));
		HollowRoutes.LOGGER.debug(s);
	}
}
