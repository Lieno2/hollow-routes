package dev.hollowroutes.auto;

import net.minecraft.core.BlockPos;

import java.util.HashMap;

/**
 * How a player can walk between blocks: 8 directions, no corner cutting,
 * 1-block jumps up, drops of up to 4. Positions are feet blocks.
 * Shared by the route builder (Dijkstra) and the live path preview (A*).
 */
public final class WalkGraph {
	public interface Edge {
		void accept(int x, int y, int z, double cost);
	}

	public static final int MAX_DROP = 4;
	public static final double JUMP_COST = 0.8, DROP_COST = 0.25;

	private final RouteBuilder.Terrain world;
	private final HashMap<Long, Byte> cache = new HashMap<>();

	public WalkGraph(RouteBuilder.Terrain world) {
		this.world = world;
	}

	public void clear() {
		cache.clear();
	}

	private byte kind(int x, int y, int z) {
		long k = BlockPos.asLong(x, y, z);
		Byte c = cache.get(k);
		if (c != null) return c;
		byte v = world.kind(x, y, z);
		cache.put(k, v);
		return v;
	}

	public boolean passable(int x, int y, int z) {
		return kind(x, y, z) == RouteBuilder.Terrain.PASS;
	}

	public boolean passable2(int x, int y, int z) {
		return passable(x, y, z) && passable(x, y + 1, z);
	}

	public boolean standable(int x, int y, int z) {
		return passable2(x, y, z) && kind(x, y - 1, z) == RouteBuilder.Terrain.SOLID;
	}

	public void neighbors(int x, int y, int z, Edge out) {
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				if (dx == 0 && dz == 0) continue;
				boolean diag = dx != 0 && dz != 0;
				if (diag && !(passable2(x + dx, y, z) && passable2(x, y, z + dz))) continue; // no corner cutting
				double base = diag ? 1.4142 : 1.0;
				int nx = x + dx, nz = z + dz;
				if (standable(nx, y, nz)) {
					out.accept(nx, y, nz, base);
				} else if (!passable(nx, y, nz)) {
					// jump up one block
					if (passable(x, y + 2, z) && standable(nx, y + 1, nz)) out.accept(nx, y + 1, nz, base + JUMP_COST);
				} else if (passable(nx, y + 1, nz)) {
					// walk off an edge and fall
					for (int drop = 1; drop <= MAX_DROP; drop++) {
						int ny = y - drop;
						if (standable(nx, ny, nz)) {
							out.accept(nx, ny, nz, base + DROP_COST * drop);
							break;
						}
						if (!passable(nx, ny, nz)) break;
					}
				}
			}
		}
	}
}
