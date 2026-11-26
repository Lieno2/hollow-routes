package dev.hollowroutes.smart;

import dev.hollowroutes.HollowRoutes;
import dev.hollowroutes.RouteState;
import dev.hollowroutes.Settings;
import dev.hollowroutes.mobs.MobTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Per-waypoint mob state for the loaded route:
 * <ul>
 *   <li>when its mob was last killed (or found missing), to show respawn countdowns</li>
 *   <li>learned respawn times (kill → next spawn at the same point)</li>
 *   <li>"next waypoint" choice by distance + respawn timers (smart order)</li>
 *   <li>advance when the current waypoint's mob dies, skip waypoints other players stand on</li>
 * </ul>
 */
public final class SmartRouting {
	private static long[] lastCleared = new long[0];   // ms, -1 = unknown / mob is up
	private static double[] learned = new double[0];   // ms, per point, -1 = not learned
	private static double globalLearned = -1;          // ms
	private static int occupiedTicks;
	private static int occupiedStep = -1;
	private static long lastRouteSave;

	private SmartRouting() {}

	public static void init() {
		MobTracker.addListener(new MobTracker.Listener() {
			@Override
			public void onSpawn(MobTracker.Mob mob) {
				spawned(mob);
			}

			@Override
			public void onDeath(MobTracker.Mob mob) {
				died(mob);
			}
		});
	}

	/** Called when a route is (re)built. */
	public static void reset(int steps, double routeRespawnSeconds) {
		lastCleared = new long[steps];
		learned = new double[steps];
		Arrays.fill(lastCleared, -1);
		Arrays.fill(learned, -1);
		globalLearned = routeRespawnSeconds > 0 ? routeRespawnSeconds * 1000 : -1;
		occupiedTicks = 0;
		occupiedStep = -1;
	}

	// ---------------------------------------------------------------- events

	private static void spawned(MobTracker.Mob mob) {
		if (!active()) return;
		int i = nearestStep(mob.firstFeet, Settings.get().autoMergeRadius + 1.5);
		if (i < 0) return;
		long now = System.currentTimeMillis();
		if (Settings.get().respawnLearn && lastCleared[i] > 0) {
			double sample = now - lastCleared[i];
			if (sample > 2_000 && sample < 600_000) {
				learned[i] = learned[i] < 0 ? sample : learned[i] * 0.7 + sample * 0.3;
				globalLearned = globalLearned < 0 ? sample : globalLearned * 0.8 + sample * 0.2;
				saveLearned();
			}
		}
		lastCleared[i] = -1;
	}

	private static void died(MobTracker.Mob mob) {
		if (!active()) return;
		Settings cfg = Settings.get();
		int i = nearestStep(BlockPos.containing(mob.lastPos), cfg.killRadius);
		if (i < 0) return;
		lastCleared[i] = System.currentTimeMillis();
		if (cfg.advanceOnKill && !RouteState.paused && cfg.mode == Settings.MODE_STEPS && i == RouteState.step) {
			RouteState.advance(Minecraft.getInstance(), RouteState.Reason.KILL);
		}
	}

	/** You reached a waypoint and nothing is alive there: assume it was just cleared (by you or someone else). */
	public static void reachedEmpty(int i) {
		if (i >= 0 && i < lastCleared.length && lastCleared[i] < 0) lastCleared[i] = System.currentTimeMillis();
	}

	// ---------------------------------------------------------------- per tick

	/** Skip the current waypoint if a real player has been standing on it for a while. */
	public static void tick(Minecraft mc) {
		Settings cfg = Settings.get();
		if (!active() || RouteState.paused || !cfg.skipOccupied || cfg.mode != Settings.MODE_STEPS || mc.level == null) return;
		RouteState.Wp cur = RouteState.current();
		if (cur == null) return;
		if (RouteState.step != occupiedStep) {
			occupiedStep = RouteState.step;
			occupiedTicks = 0;
		}
		if (occupied(cur.pos())) {
			if (++occupiedTicks >= cfg.occupiedSeconds * 20) {
				occupiedTicks = 0;
				RouteState.advance(mc, RouteState.Reason.OCCUPIED);
			}
		} else {
			occupiedTicks = 0;
		}
	}

	public static boolean occupied(BlockPos feet) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null || mc.player == null) return false;
		double r = Settings.get().occupiedRadius;
		Vec3 c = new Vec3(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5);
		for (AbstractClientPlayer p : mc.level.players()) {
			if (p == mc.player) continue;
			if (p.getUUID().version() != 4) continue; // Hypixel NPCs aren't real accounts (v2 UUIDs)
			if (p.position().distanceToSqr(c) <= r * r) return true;
		}
		return false;
	}

	// ---------------------------------------------------------------- timers

	public static double respawnMs(int i) {
		if (i >= 0 && i < learned.length && learned[i] > 0) return learned[i];
		if (globalLearned > 0) return globalLearned;
		return Settings.get().respawnDefault * 1000;
	}

	/** Seconds until the point's mob is expected (0 = up now / unknown). */
	public static double readyIn(int i) {
		if (i < 0 || i >= lastCleared.length) return 0;
		if (MobTracker.aliveNear(RouteState.steps.get(i).pos(), Settings.get().killRadius) > 0) return 0;
		if (lastCleared[i] < 0) return 0;
		return Math.max(0, (lastCleared[i] + respawnMs(i) - System.currentTimeMillis()) / 1000.0);
	}

	public static boolean cooling(int i) {
		return readyIn(i) > 0.5;
	}

	public static double learnedSeconds() {
		return globalLearned > 0 ? globalLearned / 1000 : -1;
	}

	// ---------------------------------------------------------------- choosing

	/** Best next waypoint from a position: short walk, and its mob is up (or will be) when you get there. */
	public static int chooseNext(int current, Vec3 from) {
		return choose(current, from, 0, Set.of());
	}

	/** Predicted visiting order after the current waypoint (for drawing "steps ahead" in smart mode). */
	public static List<Integer> predict(int current, int count) {
		List<Integer> out = new ArrayList<>();
		if (current < 0 || current >= RouteState.steps.size()) return out;
		Set<Integer> used = new HashSet<>();
		used.add(current);
		Vec3 from = center(RouteState.steps.get(current).pos());
		Minecraft mc = Minecraft.getInstance();
		double t = mc.player == null ? 0 : mc.player.position().distanceTo(from) * 1.15 / Settings.get().walkSpeed;
		int prev = current;
		for (int k = 0; k < count && used.size() < RouteState.steps.size(); k++) {
			int next = choose(prev, from, t, used);
			if (next < 0) break;
			Vec3 to = center(RouteState.steps.get(next).pos());
			t += from.distanceTo(to) * 1.15 / Settings.get().walkSpeed;
			out.add(next);
			used.add(next);
			from = to;
			prev = next;
		}
		return out;
	}

	private static int choose(int current, Vec3 from, double timeOffset, Set<Integer> exclude) {
		Settings cfg = Settings.get();
		int n = RouteState.steps.size(), best = -1;
		double bestScore = Double.MAX_VALUE;
		for (int i = 0; i < n; i++) {
			if ((i == current && n > 1) || exclude.contains(i)) continue;
			BlockPos p = RouteState.steps.get(i).pos();
			double eta = from.distanceTo(center(p)) * 1.15 / cfg.walkSpeed;
			double wait = Math.max(0, readyIn(i) - timeOffset - eta);
			double score = eta + wait * cfg.waitWeight;
			if (MobTracker.aliveNear(p, cfg.killRadius) > 0) score -= 2;
			if (cfg.skipOccupied && occupied(p)) score += 1000;
			if (score < bestScore) {
				bestScore = score;
				best = i;
			}
		}
		return best;
	}

	// ---------------------------------------------------------------- helpers

	private static boolean active() {
		return RouteState.hasRoute() && !RouteState.steps.isEmpty() && lastCleared.length == RouteState.steps.size();
	}

	private static int nearestStep(BlockPos at, double maxDist) {
		int best = -1;
		double bd = maxDist * maxDist;
		for (int i = 0; i < RouteState.steps.size(); i++) {
			BlockPos p = RouteState.steps.get(i).pos();
			double dx = p.getX() - at.getX(), dz = p.getZ() - at.getZ(), dy = (p.getY() - at.getY()) * 0.5;
			double d = dx * dx + dy * dy + dz * dz;
			if (d <= bd) {
				bd = d;
				best = i;
			}
		}
		return best;
	}

	private static Vec3 center(BlockPos p) {
		return new Vec3(p.getX() + 0.5, p.getY(), p.getZ() + 0.5);
	}

	private static void saveLearned() {
		long now = System.currentTimeMillis();
		if (now - lastRouteSave < 20_000 || RouteState.active == null) return;
		lastRouteSave = now;
		RouteState.active.respawnSeconds = Math.round(globalLearned / 100.0) / 10.0;
		try {
			RouteState.active.save();
		} catch (Exception e) {
			HollowRoutes.LOGGER.warn("Could not save learned respawn time", e);
		}
	}
}
