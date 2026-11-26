package dev.hollowroutes;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Converts waypoints to and from the formats other SkyBlock mods share on the clipboard:
 * <ul>
 *   <li>ColeWeight: JSON array {@code [{"x":..,"y":..,"z":..,"r":0,"g":1,"b":0,"options":{"name":"1"}}]}
 *       (also read by Skyblocker, SkyHanni-style route packs, etc.)</li>
 *   <li>Skytils: {@code <Skytils-Waypoint-Data>(V1):} + base64(gzip(json)), or legacy plain base64 JSON</li>
 *   <li>Skyblocker: {@code [Skyblocker-Waypoint-Data-V1]} + base64(gzip(json)), and the legacy ordered format</li>
 * </ul>
 * Coordinates in these formats are the highlighted block (the one you stand on).
 * Hollow Routes stores the block your feet are in, i.e. one higher.
 */
public final class WaypointFormats {
	public static final List<String> EXPORT_FORMATS = List.of("hollowroutes", "coleweight", "skytils", "skyblocker");

	/** One waypoint in external coordinates (x,y,z = highlighted block). */
	public record Wp(int x, int y, int z, String name) {}

	public record Parsed(String format, String group, String island, boolean ordered, List<Wp> points) {}

	private static final String SKYBLOCKER = "[Skyblocker-Waypoint-Data-V1]";
	private static final String SKYBLOCKER_LEGACY = "[Skyblocker::OrderedWaypoints::v1]";
	private static final String SKYTILS = "<Skytils-Waypoint-Data>(V";
	private static final Gson GSON = new Gson();

	private WaypointFormats() {}

	// ================================================================== import

	/** Returns null if the text isn't a known external format (it may be a Hollow Routes route). */
	public static Parsed parse(String raw) throws IOException {
		String t = raw == null ? "" : raw.trim();
		if (t.isEmpty()) return null;

		if (t.startsWith(SKYBLOCKER)) {
			JsonArray groups = JsonParser.parseString(gunzip(t.substring(SKYBLOCKER.length()))).getAsJsonArray();
			return skyblockerGroups(groups);
		}
		if (t.startsWith(SKYBLOCKER_LEGACY)) {
			JsonObject map = JsonParser.parseString(gunzip(t.substring(SKYBLOCKER_LEGACY.length()))).getAsJsonObject();
			for (var e : map.entrySet()) {
				JsonObject g = e.getValue().getAsJsonObject();
				List<Wp> pts = new ArrayList<>();
				int i = 0;
				for (JsonElement w : g.getAsJsonArray("waypoints")) {
					int[] p = pos(w.getAsJsonObject().get("pos"));
					pts.add(new Wp(p[0], p[1], p[2], String.valueOf(++i)));
				}
				if (!pts.isEmpty()) return new Parsed("Skyblocker (legacy ordered)", str(g.get("name"), e.getKey()), null, true, pts);
			}
			return null;
		}
		if (t.startsWith(SKYTILS)) {
			String version = t.substring(SKYTILS.length(), t.indexOf(')'));
			if (!version.equals("1")) throw new IOException("Unsupported Skytils data version " + version);
			return skytils(gunzip(t.substring(t.indexOf(':') + 1)), "Skytils");
		}
		if (t.startsWith("[")) return jsonArray(JsonParser.parseString(t).getAsJsonArray());
		if (t.startsWith("{")) {
			JsonObject o = JsonParser.parseString(t).getAsJsonObject();
			if (o.has("categories")) return skytils(t, "Skytils (JSON)");
			return null; // probably a Hollow Routes route
		}
		// legacy Skytils: plain base64 JSON (sometimes gzip'd)
		try {
			byte[] bytes = Base64.getDecoder().decode(t);
			String decoded = isGzip(bytes) ? new String(new GZIPInputStream(new ByteArrayInputStream(bytes)).readAllBytes(), StandardCharsets.UTF_8)
				: new String(bytes, StandardCharsets.UTF_8);
			decoded = decoded.trim();
			if (decoded.startsWith("{") || decoded.startsWith("[")) {
				Parsed p = decoded.startsWith("[") ? jsonArray(JsonParser.parseString(decoded).getAsJsonArray()) : skytils(decoded, "Skytils (base64)");
				return p;
			}
		} catch (IllegalArgumentException ignored) {
			// not base64
		}
		return null;
	}

	/** ColeWeight list, or a bare Skytils waypoint list. */
	private static Parsed jsonArray(JsonArray arr) {
		List<Wp> pts = new ArrayList<>();
		boolean skytilsStyle = false;
		int i = 0;
		for (JsonElement e : arr) {
			JsonObject o = e.getAsJsonObject();
			String name;
			if (o.has("options") && o.get("options").isJsonObject() && o.getAsJsonObject("options").has("name")) {
				name = str(o.getAsJsonObject("options").get("name"), String.valueOf(i + 1));
			} else if (o.has("name")) {
				name = str(o.get("name"), String.valueOf(i + 1));
				skytilsStyle = true;
			} else {
				name = String.valueOf(i + 1);
			}
			pts.add(new Wp(o.get("x").getAsInt(), o.get("y").getAsInt(), o.get("z").getAsInt(), name));
			i++;
		}
		boolean ordered = !skytilsStyle || numericNames(pts);
		return new Parsed(skytilsStyle ? "Skytils (list)" : "ColeWeight", null, null, ordered, pts);
	}

	private static Parsed skytils(String json, String format) {
		JsonArray cats = JsonParser.parseString(json).getAsJsonObject().getAsJsonArray("categories");
		for (JsonElement c : cats) {
			JsonObject cat = c.getAsJsonObject();
			List<Wp> pts = new ArrayList<>();
			for (JsonElement w : cat.getAsJsonArray("waypoints")) {
				JsonObject o = w.getAsJsonObject();
				pts.add(new Wp(o.get("x").getAsInt(), o.get("y").getAsInt(), o.get("z").getAsInt(), str(o.get("name"), "")));
			}
			if (!pts.isEmpty()) {
				return new Parsed(format, str(cat.get("name"), null), str(cat.get("island"), null), numericNames(pts), pts);
			}
		}
		return null;
	}

	private static Parsed skyblockerGroups(JsonArray groups) {
		JsonObject pick = null;
		for (JsonElement g : groups) {
			JsonObject o = g.getAsJsonObject();
			if (o.getAsJsonArray("waypoints").isEmpty()) continue;
			if (pick == null || (o.has("ordered") && o.get("ordered").getAsBoolean())) pick = o;
			if (o.has("ordered") && o.get("ordered").getAsBoolean()) break;
		}
		if (pick == null) return null;
		List<Wp> pts = new ArrayList<>();
		for (JsonElement w : pick.getAsJsonArray("waypoints")) {
			JsonObject o = w.getAsJsonObject();
			int[] p = pos(o.get("pos"));
			pts.add(new Wp(p[0], p[1], p[2], textOf(o.get("name"))));
		}
		boolean ordered = pick.has("ordered") && pick.get("ordered").getAsBoolean() || numericNames(pts);
		return new Parsed("Skyblocker", str(pick.get("name"), null), str(pick.get("island"), null), ordered, pts);
	}

	// ================================================================== export

	public static String toColeweight(List<Wp> pts) {
		JsonArray arr = new JsonArray();
		for (Wp w : pts) {
			JsonObject o = new JsonObject();
			o.addProperty("x", w.x());
			o.addProperty("y", w.y());
			o.addProperty("z", w.z());
			o.addProperty("r", 0);
			o.addProperty("g", 1);
			o.addProperty("b", 0);
			JsonObject opt = new JsonObject();
			opt.addProperty("name", w.name());
			o.add("options", opt);
			arr.add(o);
		}
		return GSON.toJson(arr);
	}

	public static String toSkytils(List<Wp> pts, String name, String island) {
		JsonArray wps = new JsonArray();
		long now = System.currentTimeMillis();
		for (Wp w : pts) {
			JsonObject o = new JsonObject();
			o.addProperty("name", w.name());
			o.addProperty("x", w.x());
			o.addProperty("y", w.y());
			o.addProperty("z", w.z());
			o.addProperty("enabled", true);
			o.addProperty("color", 0x8000FF00);
			o.addProperty("addedAt", now);
			wps.add(o);
		}
		JsonObject cat = new JsonObject();
		cat.addProperty("name", name);
		cat.addProperty("island", island);
		cat.add("waypoints", wps);
		cat.addProperty("isExpanded", true);
		JsonArray cats = new JsonArray();
		cats.add(cat);
		JsonObject root = new JsonObject();
		root.add("categories", cats);
		return "<Skytils-Waypoint-Data>(V1):" + gzip(GSON.toJson(root));
	}

	public static String toSkyblocker(List<Wp> pts, String name, String island, boolean ordered) {
		JsonArray wps = new JsonArray();
		for (Wp w : pts) {
			JsonObject o = new JsonObject();
			JsonArray pos = new JsonArray();
			pos.add(w.x());
			pos.add(w.y());
			pos.add(w.z());
			o.add("pos", pos);
			o.addProperty("name", w.name());
			JsonArray color = new JsonArray();
			color.add(0f);
			color.add(1f);
			color.add(0f);
			o.add("colorComponents", color);
			o.addProperty("alpha", 0.5f);
			o.addProperty("shouldRender", true);
			wps.add(o);
		}
		JsonObject g = new JsonObject();
		g.addProperty("name", name);
		g.addProperty("island", island);
		g.add("waypoints", wps);
		g.addProperty("ordered", ordered);
		g.addProperty("renderThroughWalls", true);
		JsonArray groups = new JsonArray();
		groups.add(g);
		return SKYBLOCKER + gzip(GSON.toJson(groups));
	}

	// ================================================================== helpers

	private static int[] pos(JsonElement e) {
		if (e.isJsonArray()) {
			JsonArray a = e.getAsJsonArray();
			return new int[]{a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt()};
		}
		JsonObject o = e.getAsJsonObject();
		return new int[]{o.get("x").getAsInt(), o.get("y").getAsInt(), o.get("z").getAsInt()};
	}

	/** Text component as plain string: "abc", {"text":"abc"} or ["", {...}]. */
	private static String textOf(JsonElement e) {
		if (e == null || e.isJsonNull()) return "";
		if (e.isJsonPrimitive()) return e.getAsString();
		StringBuilder sb = new StringBuilder();
		if (e.isJsonArray()) {
			for (JsonElement x : e.getAsJsonArray()) sb.append(textOf(x));
		} else {
			JsonObject o = e.getAsJsonObject();
			if (o.has("text")) sb.append(o.get("text").getAsString());
			if (o.has("extra")) sb.append(textOf(o.get("extra")));
		}
		return sb.toString();
	}

	private static String str(JsonElement e, String def) {
		return e == null || e.isJsonNull() ? def : e.getAsString();
	}

	private static boolean numericNames(List<Wp> pts) {
		if (pts.isEmpty()) return false;
		for (Wp w : pts) if (!w.name().trim().matches("\\d+")) return false;
		return true;
	}

	private static boolean isGzip(byte[] b) {
		return b.length > 2 && (b[0] & 0xFF) == 0x1F && (b[1] & 0xFF) == 0x8B;
	}

	private static String gunzip(String b64) throws IOException {
		try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(b64.trim())))) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private static String gzip(String s) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
			gz.write(s.getBytes(StandardCharsets.UTF_8));
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
		return Base64.getEncoder().encodeToString(out.toByteArray());
	}
}
