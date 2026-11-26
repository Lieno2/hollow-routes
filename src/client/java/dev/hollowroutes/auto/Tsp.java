package dev.hollowroutes.auto;

/**
 * Orders points into a short tour. Node 0 is the start (the anchor) and stays first.
 * Nearest-neighbour start, then 2-opt and Or-opt until nothing improves.
 * Pure Java on purpose (no Minecraft classes), so it can be tested on its own.
 */
public final class Tsp {
	private Tsp() {}

	/**
	 * @param d      symmetric cost matrix, d[i][j] = cost between node i and j
	 * @param closed true = loop back to node 0 at the end, false = open path starting at 0
	 * @return visiting order, always starting with 0 and containing every node once
	 */
	public static int[] solve(double[][] d, boolean closed) {
		int n = d.length;
		if (n <= 2) {
			int[] t = new int[n];
			for (int i = 0; i < n; i++) t[i] = i;
			return t;
		}
		if (n <= 15) return exact(d, closed);

		// local search from nearest-neighbour, then from random starts; keep the best
		int[] best = improve(d, nearestNeighbour(d), closed);
		double bestLen = length(d, best, closed);
		java.util.Random rnd = new java.util.Random(42);
		int restarts = n <= 60 ? 40 : n <= 150 ? 15 : 4;
		for (int r = 0; r < restarts; r++) {
			int[] t = randomGreedy(d, rnd);
			improve(d, t, closed);
			double len = length(d, t, closed);
			if (len < bestLen - 1e-9) {
				bestLen = len;
				best = t;
			}
		}
		return best;
	}

	private static int[] improve(double[][] d, int[] tour, boolean closed) {
		boolean improved = true;
		int rounds = 0;
		while (improved && rounds++ < 200) {
			improved = twoOpt(d, tour, closed);
			improved |= orOpt(d, tour, closed);
		}
		return tour;
	}

	/** Nearest neighbour that sometimes takes the 2nd closest, for varied starting tours. */
	private static int[] randomGreedy(double[][] d, java.util.Random rnd) {
		int n = d.length;
		int[] tour = new int[n];
		boolean[] used = new boolean[n];
		used[0] = true;
		for (int k = 1; k < n; k++) {
			int prev = tour[k - 1], b1 = -1, b2 = -1;
			for (int j = 0; j < n; j++) {
				if (used[j]) continue;
				if (b1 < 0 || d[prev][j] < d[prev][b1]) { b2 = b1; b1 = j; }
				else if (b2 < 0 || d[prev][j] < d[prev][b2]) b2 = j;
			}
			int pick = b2 >= 0 && rnd.nextInt(3) == 0 ? b2 : b1;
			tour[k] = pick;
			used[pick] = true;
		}
		return tour;
	}

	/** Held–Karp dynamic programming: exact optimum, fine up to ~15 nodes. */
	private static int[] exact(double[][] d, boolean closed) {
		int n = d.length, m = n - 1, full = (1 << m) - 1;
		double[][] dp = new double[1 << m][m];
		int[][] parent = new int[1 << m][m];
		for (double[] row : dp) java.util.Arrays.fill(row, Double.MAX_VALUE);
		for (int j = 0; j < m; j++) dp[1 << j][j] = d[0][j + 1];
		for (int mask = 1; mask <= full; mask++) {
			for (int j = 0; j < m; j++) {
				double cur = dp[mask][j];
				if ((mask & (1 << j)) == 0 || cur == Double.MAX_VALUE) continue;
				for (int k = 0; k < m; k++) {
					if ((mask & (1 << k)) != 0) continue;
					int nm = mask | (1 << k);
					double v = cur + d[j + 1][k + 1];
					if (v < dp[nm][k]) {
						dp[nm][k] = v;
						parent[nm][k] = j;
					}
				}
			}
		}
		int last = 0;
		double best = Double.MAX_VALUE;
		for (int j = 0; j < m; j++) {
			double v = dp[full][j] + (closed ? d[j + 1][0] : 0);
			if (v < best) { best = v; last = j; }
		}
		int[] tour = new int[n];
		int mask = full;
		for (int pos = n - 1; pos >= 1; pos--) {
			tour[pos] = last + 1;
			int p = parent[mask][last];
			mask &= ~(1 << last);
			last = p;
		}
		tour[0] = 0;
		return tour;
	}

	public static double length(double[][] d, int[] tour, boolean closed) {
		double sum = 0;
		for (int i = 0; i + 1 < tour.length; i++) sum += d[tour[i]][tour[i + 1]];
		if (closed && tour.length > 1) sum += d[tour[tour.length - 1]][tour[0]];
		return sum;
	}

	private static int[] nearestNeighbour(double[][] d) {
		int n = d.length;
		int[] tour = new int[n];
		boolean[] used = new boolean[n];
		used[0] = true;
		for (int k = 1; k < n; k++) {
			int prev = tour[k - 1], best = -1;
			for (int j = 0; j < n; j++) {
				if (!used[j] && (best < 0 || d[prev][j] < d[prev][best])) best = j;
			}
			tour[k] = best;
			used[best] = true;
		}
		return tour;
	}

	/** Reverse tour[i..j] when that shortens the tour. Position 0 never moves. */
	private static boolean twoOpt(double[][] d, int[] t, boolean closed) {
		int n = t.length;
		boolean any = false;
		for (int i = 1; i < n - 1; i++) {
			for (int j = i + 1; j < n; j++) {
				int a = t[i - 1], b = t[i], c = t[j];
				double delta;
				if (j == n - 1) {
					delta = closed ? d[a][c] + d[b][t[0]] - d[a][b] - d[c][t[0]] : d[a][c] - d[a][b];
				} else {
					int e = t[j + 1];
					delta = d[a][c] + d[b][e] - d[a][b] - d[c][e];
				}
				if (delta < -1e-9) {
					reverse(t, i, j);
					any = true;
				}
			}
		}
		return any;
	}

	/** Move a segment of 1–3 nodes to a better place (optionally reversed). */
	private static boolean orOpt(double[][] d, int[] t, boolean closed) {
		int n = t.length;
		boolean any = false;
		for (int len = 1; len <= 3; len++) {
			for (int i = 1; i + len - 1 < n; i++) {
				int segEnd = i + len - 1;
				int prev = t[i - 1];
				int next = segEnd + 1 < n ? t[segEnd + 1] : (closed ? t[0] : -1);
				int s0 = t[i], s1 = t[segEnd];
				double removeGain = d[prev][s0] + (next >= 0 ? d[s1][next] - d[prev][next] : 0);
				// d[prev][s0] + d[s1][next] - d[prev][next] is what we save by cutting the segment out

				double bestDelta = -1e-9;
				int bestPos = -1;
				boolean bestRev = false;
				for (int p = 0; p < n; p++) {
					if (p >= i - 1 && p <= segEnd) continue; // inserting next to itself
					int u = t[p];
					int v = p + 1 < n ? t[p + 1] : (closed ? t[0] : -1);
					if (v == s0) continue;
					double baseUV = v >= 0 ? d[u][v] : 0;
					double fwd = d[u][s0] + (v >= 0 ? d[s1][v] : 0) - baseUV;
					double rev = d[u][s1] + (v >= 0 ? d[s0][v] : 0) - baseUV;
					double delta = Math.min(fwd, rev) - removeGain;
					if (delta < bestDelta) {
						bestDelta = delta;
						bestPos = p;
						bestRev = rev < fwd;
					}
				}
				if (bestPos >= 0) {
					move(t, i, len, bestPos, bestRev);
					any = true;
				}
			}
		}
		return any;
	}

	private static void reverse(int[] t, int i, int j) {
		while (i < j) {
			int x = t[i];
			t[i++] = t[j];
			t[j--] = x;
		}
	}

	/** Remove t[i..i+len-1] and insert it right after the element currently at index p. */
	private static void move(int[] t, int i, int len, int p, boolean reversed) {
		int n = t.length;
		int[] seg = new int[len];
		System.arraycopy(t, i, seg, 0, len);
		if (reversed) reverse(seg, 0, len - 1);
		int[] rest = new int[n - len];
		int k = 0, newP = -1;
		for (int x = 0; x < n; x++) {
			if (x >= i && x < i + len) continue;
			if (x == p) newP = k;
			rest[k++] = t[x];
		}
		int out = 0;
		for (int x = 0; x < rest.length; x++) {
			t[out++] = rest[x];
			if (x == newP) for (int s : seg) t[out++] = s;
		}
	}
}
