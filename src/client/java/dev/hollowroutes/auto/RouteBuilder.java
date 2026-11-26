package dev.hollowroutes.auto;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.PriorityQueue;

/**
 * Builds the visiting order for a set of points (node 0 = anchor).
 * <p>
 * Costs between points are real walking distances found with Dijkstra over the
 * blocks the client has loaded (walk, diagonal, 1-block jumps, drops up to 4).
 * Pairs that can't be connected (unloaded chunks, needs mining/teleport) fall
 * back to straight-line distance × {@link #FALLBACK_FACTOR}.
 * <p>
 * The search runs in small slices on the client thread ({@link #step(long)}), so the
 * game never freezes and the world is only read from the thread that owns it.
 */
public final class RouteBuilder {
	public static final double FALLBACK_FACTOR = 1.4;
	private static final int MAX_NODES_PER_SEARCH = 120_000;
	private static final int MARGIN = 24;      // how far outside the points' bounding box paths may go

	/** What a block is, for pathfinding. */
	public interface Terrain {
		byte PASS = 1, SOLID = 2, BAD = 3;

		byte kind(int x, int y, int z);

		static Terrain of(ClientLevel level) {
			return (x, y, z) -> {
				BlockPos p = new BlockPos(x, y, z);
				if (!level.hasChunkAt(p)) return BAD;
				BlockState s = level.getBlockState(p);
				if (s.is(Blocks.LAVA) || s.is(Blocks.FIRE)) return BAD;
				return s.getCollisionShape(level, p).isEmpty() ? PASS : SOLID;
			};
		}
	}

	private final Terrain world;
	private final List<BlockPos> nodes;
	private final boolean terrain;
	private final boolean closed;
	private final double[][] cost;
	private final boolean[][] found;

	private final int minX, maxX, minY, maxY, minZ, maxZ;
	private final WalkGraph graph;

	// current Dijkstra
	private int source = 0;
	private HashMap<Long, Double> dist;
	private PriorityQueue<double[]> queue;
	private HashMap<Long, Integer> targets;
	private int remainingTargets;
	private int expanded;

	private int[] result;
	private int pathsFound;

	public RouteBuilder(ClientLevel level, List<BlockPos> nodes, boolean terrain, boolean closed) {
		this(Terrain.of(level), nodes, terrain, closed);
	}

	public RouteBuilder(Terrain world, List<BlockPos> nodes, boolean terrain, boolean closed) {
		this.world = world;
		this.graph = new WalkGraph(world);
		this.nodes = new ArrayList<>(nodes);
		this.terrain = terrain;
		this.closed = closed;
		int n = nodes.size();
		cost = new double[n][n];
		found = new boolean[n][n];
		int x0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, y0 = x0, y1 = x1, z0 = x0, z1 = x1;
		for (BlockPos p : nodes) {
			x0 = Math.min(x0, p.getX()); x1 = Math.max(x1, p.getX());
			y0 = Math.min(y0, p.getY()); y1 = Math.max(y1, p.getY());
			z0 = Math.min(z0, p.getZ()); z1 = Math.max(z1, p.getZ());
		}
		minX = x0 - MARGIN; maxX = x1 + MARGIN;
		minY = y0 - 12; maxY = y1 + 12;
		minZ = z0 - MARGIN; maxZ = z1 + MARGIN;
		if (!terrain || n < 2) source = n; // skip straight to solving
	}

	public boolean done() {
		return result != null;
	}

	/** 0..1 */
	public float progress() {
		return result != null ? 1f : nodes.size() == 0 ? 0f : (float) source / nodes.size();
	}

	public int[] order() {
		return result;
	}

	public double[][] costs() {
		return cost;
	}

	public boolean[][] found() {
		return found;
	}

	/** Straight-line distances between nodes. */
	public double[][] straight() {
		int n = nodes.size();
		double[][] d = new double[n][n];
		for (int i = 0; i < n; i++) for (int j = 0; j < n; j++) d[i][j] = Math.sqrt(nodes.get(i).distSqr(nodes.get(j)));
		return d;
	}

	public int pathsFound() {
		return pathsFound;
	}

	public int pairCount() {
		return nodes.size() * (nodes.size() - 1) / 2;
	}

	/** Work for at most budgetNanos. Returns true when finished. */
	public boolean step(long budgetNanos) {
		if (result != null) return true;
		long end = System.nanoTime() + budgetNanos;
		while (source < nodes.size()) {
			if (dist == null) beginSearch(source);
			if (runSearch(end)) {
				dist = null;
				source++;
			}
			if (System.nanoTime() > end) return false;
		}
		finish();
		return true;
	}

	// ---------------------------------------------------------------- dijkstra

	private void beginSearch(int s) {
		dist = new HashMap<>();
		queue = new PriorityQueue<>((a, b) -> Double.compare(a[0], b[0]));
		targets = new HashMap<>();
		// only search for nodes we don't already have (costs are made symmetric later)
		for (int j = 0; j < nodes.size(); j++) {
			if (j != s && !found[s][j]) targets.put(nodes.get(j).asLong(), j);
		}
		remainingTargets = targets.size();
		expanded = 0;
		long start = nodes.get(s).asLong();
		dist.put(start, 0.0);
		queue.add(new double[]{0, Double.longBitsToDouble(start)});
	}

	/** Returns true when this source's search is complete. */
	private boolean runSearch(long end) {
		int checkEvery = 0;
		while (!queue.isEmpty()) {
			if (remainingTargets == 0 || expanded > MAX_NODES_PER_SEARCH) return true;
			if (++checkEvery % 512 == 0 && System.nanoTime() > end) return false;

			double[] top = queue.poll();
			long key = Double.doubleToRawLongBits(top[1]);
			double d = top[0];
			Double known = dist.get(key);
			if (known != null && known < d) continue;
			expanded++;

			Integer target = targets.remove(key);
			if (target != null) {
				record(source, target, d);
				remainingTargets--;
			}

			int x = BlockPos.getX(key), y = BlockPos.getY(key), z = BlockPos.getZ(key);
			graph.neighbors(x, y, z, (nx, ny, nz, c) -> relax(nx, ny, nz, d + c));
		}
		return true;
	}

	private void relax(int x, int y, int z, double nd) {
		if (x < minX || x > maxX || y < minY || y > maxY || z < minZ || z > maxZ) return;
		long k = BlockPos.asLong(x, y, z);
		Double old = dist.get(k);
		if (old == null || nd < old) {
			dist.put(k, nd);
			queue.add(new double[]{nd, Double.longBitsToDouble(k)});
		}
	}

	private void record(int a, int b, double d) {
		if (!found[a][b] || d < cost[a][b]) {
			if (!found[a][b] && !found[b][a]) pathsFound++;
			cost[a][b] = cost[b][a] = d;
			found[a][b] = found[b][a] = true;
		}
	}

	// ---------------------------------------------------------------- solve

	private void finish() {
		int n = nodes.size();
		for (int i = 0; i < n; i++) {
			for (int j = 0; j < n; j++) {
				if (i == j || found[i][j]) continue;
				BlockPos a = nodes.get(i), b = nodes.get(j);
				cost[i][j] = Math.sqrt(a.distSqr(b)) * FALLBACK_FACTOR;
			}
		}
		result = Tsp.solve(cost, closed);
		graph.clear();
	}
}
