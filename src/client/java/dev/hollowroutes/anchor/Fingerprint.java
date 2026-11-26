package dev.hollowroutes.anchor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * The blocks in a cube around a route's anchor, saved with the route. In a new lobby the
 * same cube is searched for (in all 4 rotations) to place the route automatically.
 * <p>
 * Blocks are compared by type only (not facing etc.). The score is
 * matching non-air cells ÷ cells that are non-air in either the saved or the live world,
 * so a few mined/changed blocks don't break it. Pure Java (no Minecraft types) for testing.
 */
public final class Fingerprint {
	/** Block lookup: returns a block object (anything comparable with ==), AIR, or null if not loaded. */
	public interface World {
		Object block(int x, int y, int z);
	}

	/** Blocks too common to be a good search key. */
	private static final Set<String> COMMON = Set.of(
		"minecraft:air", "minecraft:cave_air", "minecraft:void_air", "minecraft:stone", "minecraft:cobblestone",
		"minecraft:dirt", "minecraft:grass_block", "minecraft:gravel", "minecraft:andesite", "minecraft:diorite",
		"minecraft:granite", "minecraft:water", "minecraft:lava", "minecraft:deepslate", "minecraft:tuff",
		"minecraft:netherrack", "minecraft:sand", "minecraft:bedrock");
	public static final String AIR = "minecraft:air";

	public int radius;
	/** palette[0] is always air. */
	public List<String> palette = new ArrayList<>();
	public int[] cells;
	/** Cell used as the search key (a rare block). */
	public int key = -1;

	// ---------------------------------------------------------------- geometry

	public int side() {
		return radius * 2 + 1;
	}

	public int index(int dx, int dy, int dz) {
		int s = side();
		return ((dx + radius) * s + (dy + radius)) * s + (dz + radius);
	}

	public int[] offset(int index) {
		int s = side();
		int dz = index % s - radius;
		int dy = (index / s) % s - radius;
		int dx = index / (s * s) - radius;
		return new int[]{dx, dy, dz};
	}

	/** Same rotation as routes use (clockwise 0/90/180/270). */
	public static int[] rotate(int x, int z, int rotation) {
		return switch (rotation) {
			case 90 -> new int[]{-z, x};
			case 180 -> new int[]{-x, -z};
			case 270 -> new int[]{z, -x};
			default -> new int[]{x, z};
		};
	}

	// ---------------------------------------------------------------- capture

	/**
	 * @param idAt   registry id at a world position ("minecraft:stone"), "minecraft:air" for any air, null if unloaded
	 * @param rotation the loaded route's rotation, so the saved cube is in the route's own orientation
	 * @return null if the area isn't loaded or is all air
	 */
	public static Fingerprint capture(IdWorld idAt, int ax, int ay, int az, int rotation, int radius) {
		Fingerprint f = new Fingerprint();
		f.radius = radius;
		f.palette.add(AIR);
		int s = f.side();
		f.cells = new int[s * s * s];
		Map<String, Integer> pal = new HashMap<>();
		pal.put(AIR, 0);
		Map<String, Integer> counts = new HashMap<>();
		boolean anySolid = false;
		for (int i = 0; i < f.cells.length; i++) {
			int[] o = f.offset(i);
			int[] r = rotate(o[0], o[2], rotation);
			String id = idAt.id(ax + r[0], ay + o[1], az + r[1]);
			if (id == null) return null;
			Integer p = pal.get(id);
			if (p == null) {
				p = f.palette.size();
				f.palette.add(id);
				pal.put(id, p);
			}
			f.cells[i] = p;
			if (p != 0) {
				anySolid = true;
				counts.merge(id, 1, Integer::sum);
			}
		}
		if (!anySolid) return null;
		// key: the rarest uncommon block type, nearest the anchor; fall back to the rarest of any type
		String keyId = null;
		for (boolean allowCommon : new boolean[]{false, true}) {
			int best = Integer.MAX_VALUE;
			for (var e : counts.entrySet()) {
				if (!allowCommon && COMMON.contains(e.getKey())) continue;
				if (e.getValue() < best) {
					best = e.getValue();
					keyId = e.getKey();
				}
			}
			if (keyId != null) break;
		}
		int keyPal = pal.get(keyId), bestDist = Integer.MAX_VALUE;
		for (int i = 0; i < f.cells.length; i++) {
			if (f.cells[i] != keyPal) continue;
			int[] o = f.offset(i);
			int d = o[0] * o[0] + o[1] * o[1] + o[2] * o[2];
			if (d < bestDist) {
				bestDist = d;
				f.key = i;
			}
		}
		return f;
	}

	public interface IdWorld {
		String id(int x, int y, int z);
	}

	public String keyBlockId() {
		return palette.get(cells[key]);
	}

	public int solidCells() {
		int n = 0;
		for (int c : cells) if (c != 0) n++;
		return n;
	}

	// ---------------------------------------------------------------- matching

	/**
	 * Score an anchor candidate. resolved = palette entries as block objects (same objects the World returns),
	 * air = the object the World returns for air. Returns 0..1, or -1 if it can't reach minScore.
	 */
	public double score(World w, Object[] resolved, Object air, int ax, int ay, int az, int rotation, double minScore) {
		// plain terrain (stone, dirt, ...) around a structure varies between lobbies: it counts half
		if (weights == null) {
			weights = new double[palette.size()];
			for (int i = 0; i < weights.length; i++) weights[i] = COMMON.contains(palette.get(i)) ? 0.5 : 1.0;
		}
		double solid = 0;
		for (int c : cells) if (c != 0) solid += weights[c];
		double maxMiss = solid * (1 - minScore) / Math.max(minScore, 0.01) + 1;
		double union = 0, match = 0, miss = 0;
		for (int i = 0; i < cells.length; i++) {
			int[] o = offset(i);
			int[] r = rotate(o[0], o[2], rotation);
			Object actual = w.block(ax + r[0], ay + o[1], az + r[1]);
			if (actual == null) return -1; // not loaded
			boolean expAir = cells[i] == 0, actAir = actual == air;
			if (expAir && actAir) continue;
			double wt = expAir ? 0.5 : weights[cells[i]];
			union += wt;
			if (!expAir && resolved[cells[i]] == actual) {
				match += wt;
			} else if ((miss += wt) > maxMiss) {
				return -1;
			}
		}
		return union == 0 ? 0 : match / union;
	}

	private transient double[] weights;

	public Object[] resolve(Function<String, Object> resolver) {
		Object[] out = new Object[palette.size()];
		for (int i = 0; i < out.length; i++) out[i] = resolver.apply(palette.get(i));
		return out;
	}
}
