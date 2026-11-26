package dev.hollowroutes.auto;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Decides which spawn points are worth visiting, then orders the rest.
 * <p>
 * A point is dropped when it is:
 * <ul>
 *   <li><b>unreachable</b>: no walking path to any other point was found (terrain mode only)</li>
 *   <li><b>a big detour</b>: visiting it adds more than {@code maxDetour} blocks to the lap. The allowance
 *       scales with how often mobs spawn there compared to the median: {@code maxDetour × (hits/median)^hitWeight},
 *       so a busy spawn point may cost more walking than a rare one</li>
 *   <li><b>twisty</b>: the walking path to/from it is more than {@code maxTwist} times the straight-line
 *       distance (behind walls, up long stairs, around pits)</li>
 * </ul>
 * Worst offender first, one at a time, re-ordering after each removal, and never more than
 * {@code maxSkipFraction} of the points. Node 0 (the start) is never dropped.
 * Pure Java so it can be tested without Minecraft.
 */
public final class Pruner {
	public record Params(boolean terrain, boolean skipUnreachable, double maxDetour, double hitWeight,
						 double maxTwist, double maxSkipFraction) {}

	/** tour = original node indices, starting with 0. skipped = node index → reason. */
	public record Result(int[] tour, Map<Integer, String> skipped) {}

	private Pruner() {}

	public static Result run(double[][] cost, double[][] straight, boolean[][] found, int[] hits, boolean closed, Params p) {
		int n = cost.length;
		Map<Integer, String> skipped = new LinkedHashMap<>();
		List<Integer> kept = new ArrayList<>();
		for (int i = 0; i < n; i++) kept.add(i);
		int maxSkips = (int) Math.floor((n - 1) * p.maxSkipFraction());

		// 1) unreachable points — only if pathfinding worked at all (otherwise everything would look unreachable)
		if (p.terrain() && p.skipUnreachable() && anyFound(found)) {
			for (int i = 1; i < n && skipped.size() < maxSkips; i++) {
				boolean any = false;
				for (int j = 0; j < n && !any; j++) any = j != i && found[i][j];
				if (!any) {
					skipped.put(i, "unreachable");
					kept.remove(Integer.valueOf(i));
				}
			}
		}

		double median = median(hits, kept);

		// 2) detours and twisty paths
		while (kept.size() > 2 && skipped.size() < maxSkips && (p.maxDetour() > 0 || p.maxTwist() > 0)) {
			int[] tour = solve(cost, kept, closed);
			int m = tour.length;
			int worst = -1;
			double worstScore = 1.0;
			String worstReason = null;
			for (int k = 1; k < m; k++) {
				int v = tour[k], prev = tour[k - 1];
				int next = k + 1 < m ? tour[k + 1] : (closed ? tour[0] : -1);
				double weight = Math.pow(Math.max(1, hits[v]) / median, p.hitWeight());

				double detour = next >= 0 ? cost[prev][v] + cost[v][next] - cost[prev][next] : cost[prev][v];
				double detourScore = p.maxDetour() > 0 ? detour / (p.maxDetour() * weight) : 0;

				double twist = twist(cost, straight, found, prev, v, next);
				double twistScore = p.maxTwist() > 0 ? twist / (p.maxTwist() * Math.sqrt(weight)) : 0;

				double score = Math.max(detourScore, twistScore);
				if (score > worstScore) {
					worstScore = score;
					worst = v;
					worstReason = detourScore >= twistScore
						? "detour +" + Math.round(detour) + " blocks"
						: String.format("twisty path ×%.1f", twist);
				}
			}
			if (worst < 0) break;
			skipped.put(worst, worstReason);
			kept.remove(Integer.valueOf(worst));
		}

		return new Result(solve(cost, kept, closed), skipped);
	}

	/** Average of path/straight ratios of the point's two route edges (only edges with a real path and > 4 blocks). */
	private static double twist(double[][] cost, double[][] straight, boolean[][] found, int prev, int v, int next) {
		double sum = 0;
		int count = 0;
		for (int u : new int[]{prev, next}) {
			if (u < 0 || !found[u][v] || straight[u][v] < 4) continue;
			sum += cost[u][v] / straight[u][v];
			count++;
		}
		return count == 0 ? 0 : sum / count;
	}

	private static int[] solve(double[][] cost, List<Integer> kept, boolean closed) {
		int m = kept.size();
		double[][] sub = new double[m][m];
		for (int a = 0; a < m; a++) for (int b = 0; b < m; b++) sub[a][b] = cost[kept.get(a)][kept.get(b)];
		int[] local = Tsp.solve(sub, closed);
		int[] out = new int[m];
		for (int k = 0; k < m; k++) out[k] = kept.get(local[k]);
		return out;
	}

	private static boolean anyFound(boolean[][] found) {
		for (boolean[] row : found) for (boolean b : row) if (b) return true;
		return false;
	}

	private static double median(int[] hits, List<Integer> kept) {
		int[] h = kept.stream().filter(i -> i != 0).mapToInt(i -> Math.max(1, hits[i])).sorted().toArray();
		if (h.length == 0) return 1;
		return h.length % 2 == 1 ? h[h.length / 2] : (h[h.length / 2 - 1] + h[h.length / 2]) / 2.0;
	}
}
