package dev.hollowroutes.auto;

import dev.hollowroutes.HollowRoutes;
import dev.hollowroutes.Route;
import dev.hollowroutes.RouteState;
import dev.hollowroutes.Settings;
import dev.hollowroutes.mobs.MobTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Auto mode: watches for mobs (default "Automaton") that newly spawn near you,
 * stores the block they spawned on relative to the anchor, and when stopped
 * orders those spawn points into a short walking route.
 * <p>
 * "Newly spawned" = an entity id the client has never seen during this session
 * that appears within the detect distance. Everything already loaded when you
 * start is ignored, and a mob that walks out of range and back keeps its id, so
 * it's ignored too. Mobs that first walk into range from far away appear near
 * the edge of the tracking range, which the detect distance filters out.
 * <p>
 * Purely observational: nothing here moves, aims or clicks.
 */
public final class AutoMode {
	public enum Phase { OFF, COLLECTING, BUILDING }

	private record Change(int index, boolean added) {}

	private static Phase phase = Phase.OFF;
	private static Route route;
	private static BlockPos anchor;
	private static int rotation;
	private static ClientLevel level;
	private static final ArrayDeque<Change> history = new ArrayDeque<>();
	private static long ticks;
	private static long lastDetectTick = -1;
	private static int detectionsThisSession;

	private static RouteBuilder builder;
	private static BlockPos tourStart;
	private static List<Route.Spawn> building;

	private AutoMode() {}

	public static Phase phase() { return phase; }
	public static boolean isCollecting() { return phase == Phase.COLLECTING; }
	public static boolean isActive() { return phase != Phase.OFF; }
	public static Route route() { return route; }
	public static BlockPos anchor() { return anchor; }

	// ------------------------------------------------------------------ control

	/** Start (or continue, if the route already has spawn data) collecting. */
	public static String start(Minecraft mc, String name, BlockPos anchorPos) {
		return start(mc, name, anchorPos, false);
	}

	/** absolute = fixed world coordinates (islands that never move); the tour then starts where you stand. */
	public static String start(Minecraft mc, String name, BlockPos standing, boolean absolute) {
		BlockPos anchorPos = absolute ? BlockPos.ZERO : standing;
		tourStart = standing;
		Route existing = null;
		try {
			existing = Route.load(name);
		} catch (Exception e) {
			HollowRoutes.LOGGER.warn("Could not read route {}", name, e);
		}
		route = existing != null ? existing : new Route(name);
		route.name = name;
		route.autoMob = Settings.get().autoMob;
		if (existing == null) route.absolute = absolute;
		else if (existing.absolute != absolute) {
			return null; // caller reports the mismatch
		}
		anchor = anchorPos;
		rotation = 0;
		level = mc.level;
		history.clear();
		detectionsThisSession = 0;
		lastDetectTick = -1;
		phase = Phase.COLLECTING;
		if (!route.absolute) {
			var fp = dev.hollowroutes.anchor.AnchorService.capture(level, anchor, 0);
			if (fp != null) route.fingerprint = fp;
		}
		RouteState.refreshCommands();
		return route.spawns.isEmpty()
			? "Watching for §e" + route.autoMob + "§r spawns. " + (absolute ? "Static route (fixed coordinates)." : "Anchor = " + fmt(anchorPos) + ".")
			: "Continuing §b" + name + "§r with §e" + route.spawns.size() + "§r known spawn points. Make sure you're on the same anchor block!";
	}

	/** Stop collecting and build the route. Returns null on success or an error message. */
	public static String stop(Minecraft mc) {
		if (phase != Phase.COLLECTING) return "Auto mode isn't collecting.";
		int minHits = Settings.get().autoMinHits;
		building = new ArrayList<>();
		for (Route.Spawn s : route.spawns) if (s.hits >= minHits) building.add(s);
		if (building.isEmpty()) {
			return route.spawns.isEmpty() ? "No spawns detected yet." : "No spawn point has " + minHits + "+ hits yet (lower Min hits in /hr menu).";
		}
		save();
		startBuild();
		return null;
	}

	/** Stop collecting without building. Data stays saved in the route file. */
	public static void cancel() {
		if (phase == Phase.COLLECTING) save();
		phase = Phase.OFF;
		builder = null;
		RouteState.refreshCommands();
	}

	/** Rebuild the order of the currently loaded route from its spawn data (e.g. with new settings). */
	public static String rebuild(Minecraft mc) {
		if (isActive()) return "Auto mode is busy.";
		if (!RouteState.hasRoute()) return "Load the route first (stand on its anchor, /hr load <name>).";
		Route r = RouteState.active;
		if (r.spawns.isEmpty()) return "Route '" + r.name + "' has no auto-mode spawn data.";
		route = r;
		anchor = RouteState.anchor;
		rotation = RouteState.rotation;
		level = mc.level;
		tourStart = mc.player != null ? mc.player.blockPosition() : null;
		int minHits = Settings.get().autoMinHits;
		building = new ArrayList<>();
		for (Route.Spawn s : r.spawns) if (s.hits >= minHits) building.add(s);
		if (building.isEmpty()) return "No spawn point has " + minHits + "+ hits.";
		startBuild();
		return null;
	}

	/** Undo the last detection (false positive). */
	public static String undo() {
		if (phase != Phase.COLLECTING) return "Auto mode isn't collecting.";
		Change c = history.pollLast();
		if (c == null) return "Nothing to undo this session.";
		if (c.added()) {
			route.spawns.remove(c.index()); // the newest added spawn is always the last element
		} else {
			route.spawns.get(c.index()).hits--;
		}
		save();
		return "Undid last detection. " + route.spawns.size() + " spawn points.";
	}

	public static String status() {
		return switch (phase) {
			case OFF -> "Auto mode is off.";
			case COLLECTING -> "Collecting §b" + route.name + "§r: " + route.spawns.size() + " spawn points, "
				+ detectionsThisSession + " spawns seen this session, " + totalHits() + " total.";
			case BUILDING -> "Building route… " + Math.round(builder.progress() * 100) + "%";
		};
	}

	// ------------------------------------------------------------------ events

	/** Spawns come from the shared {@link MobTracker}. */
	public static void init() {
		MobTracker.addListener(new MobTracker.Listener() {
			@Override
			public void onSpawn(MobTracker.Mob mob) {
				if (phase == Phase.COLLECTING && mob.entity.level() == level) register(Minecraft.getInstance(), mob.firstFeet);
			}
		});
	}

	public static void tick(Minecraft mc) {
		ticks++;
		if (phase == Phase.OFF || mc.player == null) return;

		if (mc.level != level) {
			String what = phase == Phase.BUILDING ? "Route building" : "Auto mode";
			if (phase == Phase.COLLECTING) save();
			phase = Phase.OFF;
			builder = null;
			RouteState.refreshCommands();
			msg(mc, "§e" + what + " stopped (you changed lobby). " + (route.spawns.isEmpty() ? ""
				: route.spawns.size() + " spawn points are saved; stand on the anchor and /hr auto start " + route.name + " to continue."));
			return;
		}

		if (phase == Phase.COLLECTING) {
			long ago = lastDetectTick < 0 ? -1 : (ticks - lastDetectTick) / 20;
			mc.player.sendOverlayMessage(Component.literal("§6Auto §7| §b" + route.name + " §7| §e" + route.spawns.size()
				+ " §7spawn points §7| §f" + detectionsThisSession + " §7seen" + (ago >= 0 ? " §7| last §f" + ago + "s §7ago" : "")
				+ " §7| /hr auto stop"));
		} else if (phase == Phase.BUILDING) {
			if (builder.step(10_000_000L)) {
				finishBuild(mc);
			} else {
				mc.player.sendOverlayMessage(Component.literal("§6Building route §7| §f"
					+ Math.round(builder.progress() * 100) + "% §7(walking paths between " + building.size() + " points)"));
			}
		}
	}

	private static void register(Minecraft mc, BlockPos feet) {
		// mobs can appear slightly above ground: settle onto the first block with collision below
		BlockPos p = feet;
		for (int i = 0; i < 4 && level.getBlockState(p.below()).getCollisionShape(level, p.below()).isEmpty(); i++) p = p.below();

		int rx = p.getX() - anchor.getX(), ry = p.getY() - anchor.getY(), rz = p.getZ() - anchor.getZ();
		double merge = Settings.get().autoMergeRadius;
		int bestIdx = -1;
		double best = Double.MAX_VALUE;
		for (int i = 0; i < route.spawns.size(); i++) {
			Route.Spawn s = route.spawns.get(i);
			double dx = s.x - rx, dy = s.y - ry, dz = s.z - rz;
			double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
			if (d <= merge && d < best) { best = d; bestIdx = i; }
		}
		if (bestIdx >= 0) {
			route.spawns.get(bestIdx).hits++;
			history.add(new Change(bestIdx, false));
		} else {
			route.spawns.add(new Route.Spawn(rx, ry, rz, 1));
			history.add(new Change(route.spawns.size() - 1, true));
			if (Settings.get().sound) mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_BELL, 1.2f));
		}
		detectionsThisSession++;
		lastDetectTick = ticks;
		save();
	}

	// ------------------------------------------------------------------ building

	private static void startBuild() {
		List<BlockPos> nodes = new ArrayList<>();
		nodes.add(route.absolute ? (tourStart != null ? tourStart : world(building.get(0))) : anchor);
		for (Route.Spawn s : building) nodes.add(world(s));
		builder = new RouteBuilder(level, nodes, Settings.get().autoTerrain, Settings.get().loop);
		phase = Phase.BUILDING;
		RouteState.refreshCommands();
	}

	private static void finishBuild(Minecraft mc) {
		Settings cfg = Settings.get();
		double[][] cost = builder.costs();
		int[] hits = new int[building.size() + 1];
		for (int i = 0; i < building.size(); i++) hits[i + 1] = building.get(i).hits;
		Pruner.Result pr = Pruner.run(cost, builder.straight(), builder.found(), hits, cfg.loop,
			new Pruner.Params(cfg.autoTerrain, cfg.autoSkipUnreachable, cfg.autoMaxDetour, cfg.autoHitWeight,
				cfg.autoMaxTwist, cfg.autoMaxSkipShare));
		int[] order = pr.tour();

		// keep hand-made static points, drop old "skipped" markers (they're regenerated)
		List<Route.Point> statics = new ArrayList<>();
		for (Route.Point p : route.points) if (p.fixed && (p.label == null || !p.label.startsWith(SKIPPED))) statics.add(p);
		List<Route.Point> steps = new ArrayList<>();
		for (int k = 1; k < order.length; k++) {
			Route.Spawn s = building.get(order[k] - 1);
			steps.add(new Route.Point(s.x, s.y, s.z, s.hits > 1 ? "×" + s.hits : "", false));
		}
		route.points = new ArrayList<>(steps);
		route.points.addAll(statics);
		if (cfg.autoKeepSkipped) {
			for (var e : pr.skipped().entrySet()) {
				Route.Spawn s = building.get(e.getKey() - 1);
				route.points.add(new Route.Point(s.x, s.y, s.z, SKIPPED + " ×" + s.hits + ": " + e.getValue(), true));
			}
		}
		double len = Tsp.length(cost, order, cfg.loop);
		save();

		String terrainInfo = cfg.autoTerrain
			? builder.pathsFound() + "/" + builder.pairCount() + " paths walked on real terrain"
			: "straight-line distances";
		phase = Phase.OFF;
		builder = null;
		RouteState.start(route, anchor, rotation, level);
		msg(mc, "§aBuilt route §b" + route.name + "§a: " + steps.size() + " steps, ~" + Math.round(len) + " blocks per "
			+ (cfg.loop ? "lap" : "run") + " §7(" + terrainInfo + ")."
			+ (pr.skipped().isEmpty() ? "" : "\n §eSkipped " + pr.skipped().size() + " point(s)§7: " + summarize(pr.skipped().values())
				+ (cfg.autoKeepSkipped ? " — shown as faded ★ markers, re-add them in /hr edit." : ""))
			+ "\n §aLoaded — follow the cyan box.");
	}

	public static final String SKIPPED = "skipped";

	private static String summarize(java.util.Collection<String> reasons) {
		int unreachable = 0, detour = 0, twisty = 0;
		for (String r : reasons) {
			if (r.startsWith("unreachable")) unreachable++;
			else if (r.startsWith("detour")) detour++;
			else twisty++;
		}
		List<String> parts = new ArrayList<>();
		if (detour > 0) parts.add(detour + " too far out of the way");
		if (twisty > 0) parts.add(twisty + " awkward/twisty");
		if (unreachable > 0) parts.add(unreachable + " unreachable");
		return String.join(", ", parts);
	}

	// ------------------------------------------------------------------ helpers

	public static List<BlockPos> spawnPositions() {
		List<BlockPos> out = new ArrayList<>();
		if (route != null && anchor != null) for (Route.Spawn s : route.spawns) out.add(world(s));
		return out;
	}

	private static BlockPos world(Route.Spawn s) {
		return Route.toWorld(anchor, new Route.Point(s.x, s.y, s.z, null, false), rotation);
	}

	private static int totalHits() {
		int t = 0;
		for (Route.Spawn s : route.spawns) t += s.hits;
		return t;
	}

	private static void save() {
		try {
			route.save();
		} catch (IOException e) {
			HollowRoutes.LOGGER.warn("Could not save auto route", e);
		}
	}

	private static void msg(Minecraft mc, String s) {
		if (mc.player != null) mc.player.sendSystemMessage(Component.literal("§3[HR] §r" + s));
	}

	private static String fmt(BlockPos p) {
		return p.getX() + " " + p.getY() + " " + p.getZ();
	}
}
