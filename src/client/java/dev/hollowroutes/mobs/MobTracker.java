package dev.hollowroutes.mobs;

import dev.hollowroutes.Settings;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Watches mobs whose name tag matches the configured mob name and reports
 * fresh spawns and deaths to listeners (auto mode, kill-advance, respawn timers, stats).
 * <ul>
 *   <li><b>Spawn</b>: an entity id never seen this session, first appearing within the detect
 *       distance, whose name matches within 3 seconds of appearing.</li>
 *   <li><b>Death</b>: health reaches 0, or it disappears while well inside tracking range
 *       (Hypixel removes dead mobs; mobs leaving view disappear near the edge instead).</li>
 * </ul>
 * Purely observational.
 */
public final class MobTracker {
	public static final class Mob {
		public final Entity entity;
		public final BlockPos firstFeet;
		final long loadTick;
		final boolean fresh;
		public boolean matched;
		boolean spawnReported;
		public boolean dead;
		public Vec3 lastPos;

		Mob(Entity e, long tick, boolean fresh) {
			this.entity = e;
			this.firstFeet = e.blockPosition();
			this.loadTick = tick;
			this.fresh = fresh;
			this.lastPos = e.position();
		}
	}

	public interface Listener {
		default void onSpawn(Mob mob) {}

		default void onDeath(Mob mob) {}
	}

	private static final int SPAWN_WINDOW_TICKS = 60;
	private static final int JOIN_GRACE_TICKS = 60;

	private static final Map<Integer, Mob> mobs = new HashMap<>();
	private static final Set<Integer> seen = new HashSet<>();
	private static final List<Listener> listeners = new ArrayList<>();
	private static ClientLevel level;
	private static long ticks, levelStartTick;

	private MobTracker() {}

	public static void addListener(Listener l) {
		listeners.add(l);
	}

	public static void onLoad(Entity e, ClientLevel lvl) {
		resetIfNewLevel(lvl);
		if (!trackable(e)) {
			seen.add(e.getId());
			return;
		}
		boolean firstTime = seen.add(e.getId());
		Minecraft mc = Minecraft.getInstance();
		double max = Settings.get().autoDetectDistance;
		boolean near = mc.player != null && e.position().distanceToSqr(mc.player.position()) <= max * max;
		boolean afterJoin = ticks - levelStartTick > JOIN_GRACE_TICKS;
		mobs.put(e.getId(), new Mob(e, ticks, firstTime && near && afterJoin));
	}

	public static void onUnload(Entity e, ClientLevel lvl) {
		Mob m = mobs.remove(e.getId());
		if (m == null || m.dead || !m.matched) return;
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null) return;
		// vanished well inside tracking range → it died (out-of-range mobs vanish near the edge)
		double inside = Settings.get().autoDetectDistance * 0.75;
		if (m.lastPos.distanceToSqr(mc.player.position()) <= inside * inside) {
			m.dead = true;
			for (Listener l : listeners) l.onDeath(m);
		}
	}

	public static void tick(Minecraft mc) {
		ticks++;
		if (mc.level == null) return;
		resetIfNewLevel(mc.level);
		Iterator<Mob> it = mobs.values().iterator();
		List<Mob> spawned = new ArrayList<>(), died = new ArrayList<>();
		while (it.hasNext()) {
			Mob m = it.next();
			if (m.entity.isRemoved()) continue; // unload event handles it
			m.lastPos = m.entity.position();
			if (!m.matched && matches(m.entity)) m.matched = true;
			if (m.matched && m.fresh && !m.spawnReported && ticks - m.loadTick <= SPAWN_WINDOW_TICKS) {
				m.spawnReported = true;
				spawned.add(m);
			}
			if (m.matched && !m.dead && m.entity instanceof LivingEntity le && le.isDeadOrDying()) {
				m.dead = true;
				died.add(m);
			}
		}
		for (Mob m : spawned) for (Listener l : listeners) l.onSpawn(m);
		for (Mob m : died) for (Listener l : listeners) l.onDeath(m);
	}

	/** Matching mobs that are alive within r blocks (horizontal) and ±3 vertical of a feet block. */
	public static int aliveNear(BlockPos feet, double r) {
		int n = 0;
		for (Mob m : mobs.values()) {
			if (!m.matched || m.dead || m.entity.isRemoved()) continue;
			double dx = m.lastPos.x - (feet.getX() + 0.5), dz = m.lastPos.z - (feet.getZ() + 0.5);
			double dy = m.lastPos.y - feet.getY();
			if (dx * dx + dz * dz <= r * r && Math.abs(dy) <= 3) n++;
		}
		return n;
	}

	private static void resetIfNewLevel(ClientLevel lvl) {
		if (lvl == level) return;
		level = lvl;
		mobs.clear();
		seen.clear();
		levelStartTick = ticks;
	}

	private static boolean trackable(Entity e) {
		if (e instanceof Player) return false;
		if (e instanceof ArmorStand) return Settings.get().trackArmorStands;
		return e instanceof LivingEntity;
	}

	// ---------------------------------------------------------------- name matching

	/** Hypixel shows mob names on the entity or on an armor stand just above it. */
	public static boolean matches(Entity e) {
		String want = Settings.get().autoMob.toLowerCase(Locale.ROOT).trim();
		if (want.isEmpty()) return !(e instanceof ArmorStand);
		if (e instanceof ArmorStand stand) {
			// a stand counts as a mob by itself (e.g. fishing hotspots) only if it isn't the name tag of a real mob below
			if (!nameContains(stand, want)) return false;
			return e.level().getEntitiesOfClass(LivingEntity.class, e.getBoundingBox().inflate(0.8, 3.0, 0.8),
				x -> !(x instanceof ArmorStand) && !(x instanceof Player) && x.getY() <= e.getY()).isEmpty();
		}
		if (nameContains(e, want)) return true;
		for (ArmorStand stand : e.level().getEntitiesOfClass(ArmorStand.class, e.getBoundingBox().inflate(1.0, 3.0, 1.0))) {
			if (nameContains(stand, want)) return true;
		}
		return false;
	}

	private static boolean nameContains(Entity e, String want) {
		Component name = e.getCustomName();
		if (name == null) return false;
		String plain = ChatFormatting.stripFormatting(name.getString());
		return plain != null && plain.toLowerCase(Locale.ROOT).contains(want);
	}
}
