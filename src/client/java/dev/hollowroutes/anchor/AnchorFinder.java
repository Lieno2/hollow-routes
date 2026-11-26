package dev.hollowroutes.anchor;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Searches loaded chunks around the player for a {@link Fingerprint}.
 * Only chunk sections whose palette may contain the key block are scanned
 * (cheap palette check), and every key block found is tried as the key cell
 * in all 4 rotations. Runs in time slices on the client thread.
 */
public final class AnchorFinder {
	public record Result(BlockPos anchor, int rotation, double score, double secondBest, int candidates) {}

	private final ClientLevel level;
	private final Fingerprint fp;
	private final double threshold;
	private final Block key;
	private final Object[] resolved;
	private final int[] keyOffset;
	private final List<int[]> chunks = new ArrayList<>();
	private final Fingerprint.World world;

	private int chunkIdx, sectionIdx;
	private LevelChunkSection[] sections;
	private int candidates;
	private BlockPos best;
	private int bestRot;
	private double bestScore = -1, second = -1;
	private boolean done;

	public AnchorFinder(ClientLevel level, Fingerprint fp, BlockPos center, int chunkRadius, double threshold) {
		this.level = level;
		this.fp = fp;
		this.threshold = threshold;
		this.key = block(fp.keyBlockId());
		this.resolved = fp.resolve(id -> id.equals(Fingerprint.AIR) ? Blocks.AIR : block(id));
		this.keyOffset = fp.offset(fp.key);
		this.world = (x, y, z) -> {
			BlockPos p = new BlockPos(x, y, z);
			if (!level.hasChunkAt(p)) return null;
			BlockState s = level.getBlockState(p);
			return s.isAir() ? Blocks.AIR : s.getBlock();
		};
		int ccx = center.getX() >> 4, ccz = center.getZ() >> 4;
		for (int dx = -chunkRadius; dx <= chunkRadius; dx++) {
			for (int dz = -chunkRadius; dz <= chunkRadius; dz++) chunks.add(new int[]{ccx + dx, ccz + dz});
		}
		chunks.sort(Comparator.comparingInt(c -> (c[0] - ccx) * (c[0] - ccx) + (c[1] - ccz) * (c[1] - ccz)));
		if (key == null || key == Blocks.AIR) done = true;
	}

	private static Block block(String id) {
		try {
			return BuiltInRegistries.BLOCK.getValue(Identifier.parse(id));
		} catch (Exception e) {
			return null;
		}
	}

	public boolean done() {
		return done;
	}

	public float progress() {
		return chunks.isEmpty() ? 1 : (float) chunkIdx / chunks.size();
	}

	/** Best match found (may be below the threshold), or null. */
	public Result result() {
		return best == null ? null : new Result(best, bestRot, bestScore, second, candidates);
	}

	public boolean step(long budgetNanos) {
		if (done) return true;
		long end = System.nanoTime() + budgetNanos;
		while (chunkIdx < chunks.size()) {
			if (sections == null) {
				int[] c = chunks.get(chunkIdx);
				LevelChunk chunk = level.getChunkSource().getChunk(c[0], c[1], ChunkStatus.FULL, false);
				if (chunk == null) {
					chunkIdx++;
					continue;
				}
				sections = chunk.getSections();
				sectionIdx = 0;
			}
			while (sectionIdx < sections.length) {
				LevelChunkSection sec = sections[sectionIdx];
				int si = sectionIdx++;
				if (sec == null || sec.hasOnlyAir() || !sec.getStates().maybeHas(st -> st.getBlock() == key)) continue;
				scanSection(sec, si);
				if (System.nanoTime() > end) return false;
			}
			sections = null;
			chunkIdx++;
			if (System.nanoTime() > end) return false;
		}
		done = true;
		return true;
	}

	private void scanSection(LevelChunkSection sec, int sectionIndex) {
		int[] c = chunks.get(chunkIdx);
		int baseX = c[0] << 4, baseZ = c[1] << 4, baseY = (level.getMinSectionY() + sectionIndex) << 4;
		for (int x = 0; x < 16; x++) {
			for (int y = 0; y < 16; y++) {
				for (int z = 0; z < 16; z++) {
					if (sec.getBlockState(x, y, z).getBlock() != key) continue;
					candidates++;
					int kx = baseX + x, ky = baseY + y, kz = baseZ + z;
					for (int rot = 0; rot < 360; rot += 90) {
						int[] r = Fingerprint.rotate(keyOffset[0], keyOffset[2], rot);
						int ax = kx - r[0], ay = ky - keyOffset[1], az = kz - r[1];
						double s = fp.score(world, resolved, Blocks.AIR, ax, ay, az, rot, Math.min(threshold, 0.6));
						if (s < 0) continue;
						BlockPos a = new BlockPos(ax, ay, az);
						if (s > bestScore) {
							if (best != null && !best.equals(a)) second = Math.max(second, bestScore);
							bestScore = s;
							best = a;
							bestRot = rot;
						} else if (!a.equals(best)) {
							second = Math.max(second, s);
						}
					}
				}
			}
		}
	}
}
