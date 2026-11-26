package dev.hollowroutes.auto;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.PriorityQueue;

/**
 * Live "how do I walk there" path from the player to the current waypoint.
 * A* over {@link WalkGraph}, run in small slices on the client thread and
 * re-planned when you move away from the path or the target changes.
 */
public final class PathPreview {
	private static final int MAX_NODES = 40_000;
	private static final int MAX_RANGE = 96;

	private static List<BlockPos> path = List.of();
	private static BlockPos target, plannedFrom;
	private static Search search;
	private static long lastPlan;
	private static ClientLevel level;

	private PathPreview() {}

	public static List<BlockPos> path() {
		return path;
	}

	public static void clear() {
		path = List.of();
		target = null;
		plannedFrom = null;
		search = null;
	}

	/** Call every tick with the player's feet block and the current waypoint (or null). */
	public static void tick(ClientLevel lvl, BlockPos feet, BlockPos goal, long budgetNanos) {
		if (goal == null || lvl == null) {
			clear();
			return;
		}
		if (lvl != level) {
			level = lvl;
			clear();
		}
		boolean goalChanged = !goal.equals(target);
		boolean drifted = plannedFrom != null && offPath(feet);
		long now = System.currentTimeMillis();
		if (search == null && (goalChanged || (drifted && now - lastPlan > 400))) {
			target = goal;
			if (goalChanged) path = List.of();
			if (feet.distSqr(goal) > (double) MAX_RANGE * MAX_RANGE) {
				path = List.of();
				plannedFrom = feet;
				return;
			}
			search = new Search(new WalkGraph(RouteBuilder.Terrain.of(lvl)), feet, goal);
			plannedFrom = feet;
			lastPlan = now;
		}
		if (search != null && search.step(budgetNanos)) {
			path = search.result;
			search = null;
		}
	}

	/** True when the player is more than 3 blocks from every path point (or there is no path). */
	private static boolean offPath(BlockPos feet) {
		if (path.isEmpty()) return feet.distSqr(plannedFrom) > 9;
		for (BlockPos p : path) if (p.distSqr(feet) <= 9) return false;
		return true;
	}

	private static final class Search {
		final WalkGraph graph;
		final BlockPos goal;
		final long goalKey;
		final HashMap<Long, Double> g = new HashMap<>();
		final HashMap<Long, Long> parent = new HashMap<>();
		final PriorityQueue<double[]> open = new PriorityQueue<>((a, b) -> Double.compare(a[0], b[0]));
		int expanded;
		List<BlockPos> result = List.of();

		Search(WalkGraph graph, BlockPos start, BlockPos goal) {
			this.graph = graph;
			this.goal = goal;
			this.goalKey = goal.asLong();
			long s = settle(start).asLong();
			g.put(s, 0.0);
			open.add(new double[]{h(s), Double.longBitsToDouble(s)});
		}

		/** The player may be mid-jump; search from the first standable block below. */
		BlockPos settle(BlockPos p) {
			for (int i = 0; i < 4; i++) {
				if (graph.standable(p.getX(), p.getY() - i, p.getZ())) return p.below(i);
			}
			return p;
		}

		double h(long k) {
			double dx = BlockPos.getX(k) - goal.getX(), dy = BlockPos.getY(k) - goal.getY(), dz = BlockPos.getZ(k) - goal.getZ();
			return Math.sqrt(dx * dx + dy * dy + dz * dz);
		}

		boolean step(long budget) {
			long end = System.nanoTime() + budget;
			int n = 0;
			while (!open.isEmpty()) {
				if (++n % 256 == 0 && System.nanoTime() > end) return false;
				double[] top = open.poll();
				long k = Double.doubleToRawLongBits(top[1]);
				double gk = g.get(k);
				if (top[0] > gk + h(k) + 1e-6) continue; // stale entry
				// reached (or within one block of) the goal
				if (k == goalKey || (Math.abs(BlockPos.getX(k) - goal.getX()) <= 1 && Math.abs(BlockPos.getZ(k) - goal.getZ()) <= 1
					&& Math.abs(BlockPos.getY(k) - goal.getY()) <= 1)) {
					result = rebuild(k);
					return true;
				}
				if (++expanded > MAX_NODES) return true; // give up: no path drawn
				int x = BlockPos.getX(k), y = BlockPos.getY(k), z = BlockPos.getZ(k);
				graph.neighbors(x, y, z, (nx, ny, nz, c) -> {
					long nk = BlockPos.asLong(nx, ny, nz);
					double ng = gk + c;
					Double old = g.get(nk);
					if (old == null || ng < old - 1e-9) {
						g.put(nk, ng);
						parent.put(nk, k);
						open.add(new double[]{ng + h(nk), Double.longBitsToDouble(nk)});
					}
				});
			}
			return true;
		}

		List<BlockPos> rebuild(long end) {
			List<BlockPos> raw = new ArrayList<>();
			Long k = end;
			while (k != null) {
				raw.add(BlockPos.of(k));
				k = parent.get(k);
			}
			java.util.Collections.reverse(raw);
			return smooth(raw);
		}

		/** String-pulling: skip ahead while a straight walk on the same level is clear. */
		List<BlockPos> smooth(List<BlockPos> raw) {
			if (raw.size() < 3) return raw;
			List<BlockPos> out = new ArrayList<>();
			int i = 0;
			out.add(raw.get(0));
			while (i < raw.size() - 1) {
				int j = i + 1;
				for (int k = raw.size() - 1; k > i + 1; k--) {
					if (clearLine(raw, i, k)) { j = k; break; }
				}
				out.add(raw.get(j));
				i = j;
			}
			return out;
		}

		private boolean clearLine(List<BlockPos> raw, int i, int k) {
			BlockPos a = raw.get(i), b = raw.get(k);
			for (int m = i; m <= k; m++) if (raw.get(m).getY() != a.getY()) return false; // keep jumps/drops as corners
			double dx = b.getX() - a.getX(), dz = b.getZ() - a.getZ();
			double len = Math.sqrt(dx * dx + dz * dz);
			int samples = (int) Math.ceil(len / 0.25);
			for (int t = 0; t <= samples; t++) {
				double f = samples == 0 ? 0 : (double) t / samples;
				double x = a.getX() + 0.5 + dx * f, z = a.getZ() + 0.5 + dz * f;
				// check the cells the player's body (±0.3) would touch
				for (double ox : new double[]{-0.3, 0.3}) for (double oz : new double[]{-0.3, 0.3}) {
					if (!graph.standable((int) Math.floor(x + ox), a.getY(), (int) Math.floor(z + oz))) return false;
				}
			}
			return true;
		}
	}

	/** Blocking search (tests). Empty list = no path. */
	public static List<BlockPos> findPath(RouteBuilder.Terrain t, BlockPos from, BlockPos to) {
		Search s = new Search(new WalkGraph(t), from, to);
		while (!s.step(Long.MAX_VALUE / 4)) { }
		return s.result;
	}

	/** Drop points that lie on a straight run, keeping corners and height changes. */
	static List<BlockPos> simplify(List<BlockPos> raw) {
		if (raw.size() < 3) return raw;
		List<BlockPos> out = new ArrayList<>();
		out.add(raw.get(0));
		for (int i = 1; i < raw.size() - 1; i++) {
			BlockPos a = raw.get(i - 1), b = raw.get(i), c = raw.get(i + 1);
			int dx1 = b.getX() - a.getX(), dy1 = b.getY() - a.getY(), dz1 = b.getZ() - a.getZ();
			int dx2 = c.getX() - b.getX(), dy2 = c.getY() - b.getY(), dz2 = c.getZ() - b.getZ();
			if (dx1 != dx2 || dy1 != dy2 || dz1 != dz2) out.add(b);
		}
		out.add(raw.getLast());
		return out;
	}
}
