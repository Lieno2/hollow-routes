package dev.hollowroutes;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.google.gson.annotations.SerializedName;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * A route is a list of waypoints stored as offsets from an anchor block.
 * The anchor is wherever you stand when you record / load the route, so the
 * same route works in every Crystal Hollows lobby no matter where the
 * structure generated.
 */
public final class Route {
	public static final class Point {
		public int x, y, z;
		public String label;
		/** Static points are always shown and are not part of the step order. */
		@SerializedName("static")
		public boolean fixed;

		public Point(int x, int y, int z, String label, boolean fixed) {
			this.x = x;
			this.y = y;
			this.z = z;
			this.label = label;
			this.fixed = fixed;
		}
	}

	/** A spawn location found by auto mode, relative to the anchor. hits = how often a mob spawned there. */
	public static final class Spawn {
		public int x, y, z;
		public int hits;

		public Spawn(int x, int y, int z, int hits) {
			this.x = x;
			this.y = y;
			this.z = z;
			this.hits = hits;
		}
	}

	public long stepCount() {
		return points.stream().filter(p -> !p.fixed).count();
	}

	public long staticCount() {
		return points.stream().filter(p -> p.fixed).count();
	}

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	public String name;
	public String description = "";
	/**
	 * Static route: points are fixed world coordinates (anchor = 0,0,0), for places that
	 * never move (Dwarven Mines, the End, imported routes from other mods). Dynamic routes
	 * (the default) are relative to the block you stand on when loading.
	 */
	public boolean absolute;
	/** Hypixel island id (e.g. crystal_hollows, mining_3) used when exporting to other mods. */
	public String island;
	public List<Point> points = new ArrayList<>();
	/** Raw auto-mode data; kept so you can continue collecting or rebuild the route later. */
	public List<Spawn> spawns = new ArrayList<>();
	/** Mob name auto mode was tracking (e.g. "Automaton"). */
	public String autoMob;
	/** Learned average respawn time in seconds (0 = unknown). */
	public double respawnSeconds;
	/** Block fingerprint around the anchor, used to find it automatically in new lobbies. */
	public dev.hollowroutes.anchor.Fingerprint fingerprint;

	public Route(String name) {
		this.name = name;
	}

	/** World position → offset (inverse of {@link #toWorld}). */
	public static int[] toOffset(BlockPos anchor, BlockPos world, int rotation) {
		int x = world.getX() - anchor.getX(), y = world.getY() - anchor.getY(), z = world.getZ() - anchor.getZ();
		switch (rotation) {
			case 90 -> { int t = x; x = z; z = -t; }
			case 180 -> { x = -x; z = -z; }
			case 270 -> { int t = x; x = -z; z = t; }
			default -> { }
		}
		return new int[]{x, y, z};
	}

	public Route copy() {
		Route r = fromJson(toJson());
		r.name = name;
		return r;
	}

	/** Offset → world position for a given anchor and clockwise rotation (0/90/180/270). */
	public static BlockPos toWorld(BlockPos anchor, Point p, int rotation) {
		int x = p.x, z = p.z;
		switch (rotation) {
			case 90 -> { int t = x; x = -z; z = t; }
			case 180 -> { x = -x; z = -z; }
			case 270 -> { int t = x; x = z; z = -t; }
			default -> { }
		}
		return anchor.offset(x, p.y, z);
	}

	// ---------------------------------------------------------------- storage

	public static Path dir() throws IOException {
		Path d = FabricLoader.getInstance().getConfigDir().resolve("hollowroutes");
		Files.createDirectories(d);
		return d;
	}

	public static boolean validName(String name) {
		return name.matches("[A-Za-z0-9_\\-]{1,48}");
	}

	private static Path file(String name) throws IOException {
		return dir().resolve(name + ".json");
	}

	public void save() throws IOException {
		Files.writeString(file(name), toJson(), StandardCharsets.UTF_8);
	}

	public String toJson() {
		return GSON.toJson(this);
	}

	public static Route fromJson(String json) {
		Route r = GSON.fromJson(json, Route.class);
		if (r == null || (r.points == null && r.spawns == null)) throw new JsonParseException("not a route");
		if (r.points == null) r.points = new ArrayList<>();
		if (r.spawns == null) r.spawns = new ArrayList<>();
		return r;
	}

	public static Route load(String name) throws IOException {
		Path f = file(name);
		if (!Files.exists(f)) return null;
		Route r = fromJson(Files.readString(f, StandardCharsets.UTF_8));
		r.name = name;
		return r;
	}

	public static boolean delete(String name) throws IOException {
		return Files.deleteIfExists(file(name));
	}

	public static List<String> list() {
		try (Stream<Path> s = Files.list(dir())) {
			return s.map(p -> p.getFileName().toString())
				.filter(n -> n.endsWith(".json"))
				.map(n -> n.substring(0, n.length() - 5))
				.sorted()
				.toList();
		} catch (IOException e) {
			return List.of();
		}
	}
}
