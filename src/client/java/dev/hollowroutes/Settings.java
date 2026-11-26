package dev.hollowroutes;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Persistent settings, saved to config/hollowroutes.json. */
public final class Settings {
	public static final int MODE_STEPS = 0;
	public static final int MODE_ALL = 1;

	/** 0 = step by step, 1 = show every waypoint at once (no progression). */
	public int mode = MODE_STEPS;
	/** How close (blocks) you need to get for the route to advance. */
	public double reachRadius = 2.5;
	/** How many upcoming steps to draw after the current one. */
	public int visibleAhead = 3;
	/** Fade + shrink steps that are further ahead. */
	public boolean progressive = true;
	public boolean loop = true;
	public boolean sound = true;
	/** Treat the anchor block as step #1 (useful for loops that return to the start). */
	public boolean anchorAsStep = false;
	/** Draw the green anchor marker. */
	public boolean showAnchor = true;
	/** Draw static (non-step) waypoints of the loaded route. */
	public boolean showStatic = true;
	public boolean showLabels = true;
	public boolean showLines = true;
	public boolean showTracer = true;

	// ---- auto mode
	/** Mob name to watch for (matched against the mob's name tag, case-insensitive). */
	public String autoMob = "Automaton";
	/** Only mobs that appear within this many blocks of you count as fresh spawns. */
	public double autoDetectDistance = 32;
	/** Spawns this close (blocks) to a known spawn point count as the same point. */
	public double autoMergeRadius = 2.5;
	/** Spawn points need at least this many hits to be included in the route. */
	public int autoMinHits = 1;
	/** Use real walking paths (pathfinding over loaded blocks) instead of straight lines. */
	public boolean autoTerrain = true;

	// ---- auto route weighting (skip spawn points that aren't worth the walk)
	/** Drop points no walking path could reach. */
	public boolean autoSkipUnreachable = true;
	/** Max extra blocks a point may add to the lap (for an average point). 0 = off. */
	public double autoMaxDetour = 40;
	/** How much spawn frequency matters: 0 = all points equal, 1 = a point with 2× the hits may cost 2× the detour. */
	public double autoHitWeight = 1.0;
	/** Max walking-path / straight-line ratio (twisty or awkward spots). 0 = off. */
	public double autoMaxTwist = 3.0;
	/** Never drop more than this share of the points (0–0.9). */
	public double autoMaxSkipShare = 0.5;
	/** Keep dropped points as faded static markers so you can see / re-add them in the editor. */
	public boolean autoKeepSkipped = true;

	// ---- smart routing
	/** Go to the next waypoint when a tracked mob dies on top of the current one. */
	public boolean advanceOnKill = true;
	/** How close (blocks) to the waypoint the mob has to die / stand. */
	public double killRadius = 3.0;
	/** Don't advance by walking onto a waypoint while its mob is still alive — kill it first. */
	public boolean waitForKill = true;
	/** Skip the current waypoint if another (real) player is standing on it. */
	public boolean skipOccupied = false;
	public double occupiedRadius = 4.0;
	/** How long the other player has to stay there before it's skipped. */
	public double occupiedSeconds = 1.5;
	/** Pick the next waypoint by respawn timers + distance instead of the fixed order. */
	public boolean smartOrder = false;
	/** Respawn time to assume before one has been learned (seconds). */
	public double respawnDefault = 30;
	/** Learn respawn times from what you see (spawn after a kill at the same point). */
	public boolean respawnLearn = true;
	/** Smart order: how bad waiting at a point is compared to walking (1 = a second waiting = a second walking). */
	public double waitWeight = 2.0;
	/** Your travel speed for smart order estimates (blocks/second). */
	public double walkSpeed = 5.0;
	/** Countdown labels on waypoints whose mob is respawning. */
	public boolean showTimers = true;
	/** Draw the real walking path (pathfinding) from you to the current waypoint. */
	public boolean showWalkPath = true;
	/** Also track mobs that are only an armor stand (e.g. fishing hotspots). */
	public boolean trackArmorStands = false;

	// ---- anchor finder
	/** In a new lobby, look for the route's anchor (block fingerprint) and place the route automatically. */
	public boolean anchorAutoFind = true;
	/** Route to auto-place; empty = the last route you loaded. */
	public String anchorAutoRoute = "";
	/** How much of the fingerprint has to match (0.5–1). */
	public double anchorThreshold = 0.85;
	/** Search radius around you, in chunks. */
	public int anchorSearchChunks = 6;
	/** Retry every N seconds until found (chunks load as you move). */
	public double anchorRescanSeconds = 8;
	/** Fingerprint cube half-size (3 = 7×7×7 blocks). */
	public int fingerprintRadius = 3;
	/** Remembered automatically. */
	public String lastRoute = "";

	// ---- HUD
	public boolean hudEnabled = true;
	/** Position in % of the screen. */
	public double hudX = 1, hudY = 30;
	public boolean hudOnlyWithRoute = true;
	public boolean hudShowDrops = true;

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static Settings instance = new Settings();

	public static Settings get() {
		return instance;
	}

	private static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("hollowroutes.json");
	}

	public static void load() {
		try {
			Path f = file();
			if (Files.exists(f)) {
				Settings s = GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), Settings.class);
				if (s != null) instance = s;
			}
		} catch (Exception e) {
			HollowRoutes.LOGGER.warn("Could not read hollowroutes.json, using defaults", e);
		}
		instance.clamp();
	}

	/** Save to disk and mirror into OneConfig (if installed). */
	public static void save() {
		instance.clamp();
		try {
			Files.writeString(file(), GSON.toJson(instance), StandardCharsets.UTF_8);
		} catch (Exception e) {
			HollowRoutes.LOGGER.warn("Could not save hollowroutes.json", e);
		}
		if (HollowRoutes.oneConfig) OneConfigBridge.push();
	}

	private void clamp() {
		mode = mode == MODE_ALL ? MODE_ALL : MODE_STEPS;
		reachRadius = Math.max(0.5, Math.min(10, reachRadius));
		visibleAhead = Math.max(0, Math.min(20, visibleAhead));
		if (autoMob == null) autoMob = "Automaton";
		autoMob = autoMob.trim();
		autoDetectDistance = Math.max(4, Math.min(96, autoDetectDistance));
		autoMergeRadius = Math.max(0, Math.min(8, autoMergeRadius));
		autoMinHits = Math.max(1, Math.min(20, autoMinHits));
		autoMaxDetour = Math.max(0, Math.min(300, autoMaxDetour));
		autoHitWeight = Math.max(0, Math.min(3, autoHitWeight));
		autoMaxTwist = autoMaxTwist <= 0 ? 0 : Math.max(1.2, Math.min(10, autoMaxTwist));
		autoMaxSkipShare = Math.max(0, Math.min(0.9, autoMaxSkipShare));
		killRadius = Math.max(1, Math.min(8, killRadius));
		occupiedRadius = Math.max(1, Math.min(10, occupiedRadius));
		occupiedSeconds = Math.max(0, Math.min(10, occupiedSeconds));
		respawnDefault = Math.max(1, Math.min(600, respawnDefault));
		waitWeight = Math.max(0, Math.min(10, waitWeight));
		walkSpeed = Math.max(1, Math.min(30, walkSpeed));
		if (anchorAutoRoute == null) anchorAutoRoute = "";
		if (lastRoute == null) lastRoute = "";
		anchorThreshold = Math.max(0.5, Math.min(1, anchorThreshold));
		anchorSearchChunks = Math.max(1, Math.min(16, anchorSearchChunks));
		anchorRescanSeconds = Math.max(2, Math.min(60, anchorRescanSeconds));
		fingerprintRadius = Math.max(2, Math.min(5, fingerprintRadius));
		hudX = Math.max(0, Math.min(100, hudX));
		hudY = Math.max(0, Math.min(100, hudY));
	}
}
