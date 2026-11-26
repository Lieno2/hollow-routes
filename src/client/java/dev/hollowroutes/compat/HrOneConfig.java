package dev.hollowroutes.compat;

import org.polyfrost.oneconfig.api.config.v1.Config;
import org.polyfrost.oneconfig.api.config.v1.annotations.Dropdown;
import org.polyfrost.oneconfig.api.config.v1.annotations.Slider;
import org.polyfrost.oneconfig.api.config.v1.annotations.Switch;
import org.polyfrost.oneconfig.api.config.v1.annotations.Text;

/**
 * OneConfig page. Only loaded when OneConfig is installed (see OneConfigBridge).
 * Every field is mirrored by name to {@link dev.hollowroutes.Settings}, which stays the source the mod reads.
 */
public class HrOneConfig extends Config {
	// ------------------------------------------------------------ Route
	@Dropdown(title = "Mode", category = "Route", options = {"Step by step", "Show all"},
		description = "Step by step shows the current step and a few ahead; Show all shows every waypoint at once.")
	public static int mode = 0;
	@Slider(title = "Steps ahead", category = "Route", min = 0, max = 20, step = 1)
	public static float visibleAhead = 3;
	@Slider(title = "Reach radius", category = "Route", min = 0.5f, max = 10, step = 0.5f)
	public static float reachRadius = 2.5f;
	@Switch(title = "Progressive fade", category = "Route")
	public static boolean progressive = true;
	@Switch(title = "Loop route", category = "Route")
	public static boolean loop = true;
	@Switch(title = "Sound", category = "Route")
	public static boolean sound = true;

	// ------------------------------------------------------------ Display
	@Switch(title = "Anchor as step #1", category = "Display")
	public static boolean anchorAsStep = false;
	@Switch(title = "Anchor marker", category = "Display")
	public static boolean showAnchor = true;
	@Switch(title = "Static waypoints", category = "Display")
	public static boolean showStatic = true;
	@Switch(title = "Labels", category = "Display")
	public static boolean showLabels = true;
	@Switch(title = "Path lines", category = "Display")
	public static boolean showLines = true;
	@Switch(title = "Tracer", category = "Display")
	public static boolean showTracer = true;
	@Switch(title = "Walking path", category = "Display", description = "Real walking path (pathfinding) to the current waypoint.")
	public static boolean showWalkPath = true;

	// ------------------------------------------------------------ Smart routing
	@Switch(title = "Advance on kill", category = "Smart routing", subcategory = "Kills")
	public static boolean advanceOnKill = true;
	@Slider(title = "Kill radius", category = "Smart routing", subcategory = "Kills", min = 1, max = 8, step = 0.5f)
	public static float killRadius = 3;
	@Switch(title = "Wait for kill", category = "Smart routing", subcategory = "Kills")
	public static boolean waitForKill = true;
	@Switch(title = "Skip occupied", category = "Smart routing", subcategory = "Other players")
	public static boolean skipOccupied = false;
	@Slider(title = "Occupied radius", category = "Smart routing", subcategory = "Other players", min = 1, max = 10, step = 0.5f)
	public static float occupiedRadius = 4;
	@Slider(title = "Occupied for (s)", category = "Smart routing", subcategory = "Other players", min = 0, max = 10, step = 0.5f)
	public static float occupiedSeconds = 1.5f;
	@Switch(title = "Smart order", category = "Smart routing", subcategory = "Respawn timers",
		description = "Pick the next waypoint by distance + respawn timers.")
	public static boolean smartOrder = false;
	@Switch(title = "Show timers", category = "Smart routing", subcategory = "Respawn timers")
	public static boolean showTimers = true;
	@Switch(title = "Learn respawn", category = "Smart routing", subcategory = "Respawn timers")
	public static boolean respawnLearn = true;
	@Slider(title = "Default respawn (s)", category = "Smart routing", subcategory = "Respawn timers", min = 5, max = 300, step = 5)
	public static float respawnDefault = 30;
	@Slider(title = "Wait weight", category = "Smart routing", subcategory = "Respawn timers", min = 0, max = 10, step = 0.5f)
	public static float waitWeight = 2;
	@Slider(title = "Travel speed (b/s)", category = "Smart routing", subcategory = "Respawn timers", min = 1, max = 20, step = 0.5f)
	public static float walkSpeed = 5;
	@Switch(title = "Armor-stand mobs", category = "Smart routing", subcategory = "Detection")
	public static boolean trackArmorStands = false;

	// ------------------------------------------------------------ Anchor finder
	@Switch(title = "Auto find", category = "Anchor finder", description = "Place routes automatically in new lobbies.")
	public static boolean anchorAutoFind = true;
	@Text(title = "Route to auto-place", category = "Anchor finder", placeholder = "empty = last loaded route")
	public static String anchorAutoRoute = "";
	@Slider(title = "Match needed", category = "Anchor finder", min = 0.5f, max = 1, step = 0.01f)
	public static float anchorThreshold = 0.85f;
	@Slider(title = "Search radius (chunks)", category = "Anchor finder", min = 1, max = 16, step = 1)
	public static float anchorSearchChunks = 6;
	@Slider(title = "Retry every (s)", category = "Anchor finder", min = 2, max = 60, step = 1)
	public static float anchorRescanSeconds = 8;
	@Slider(title = "Fingerprint size", category = "Anchor finder", min = 2, max = 5, step = 1)
	public static float fingerprintRadius = 3;

	// ------------------------------------------------------------ HUD
	@Switch(title = "Stats HUD", category = "HUD")
	public static boolean hudEnabled = true;
	@Switch(title = "Only with route", category = "HUD")
	public static boolean hudOnlyWithRoute = true;
	@Switch(title = "Drops", category = "HUD")
	public static boolean hudShowDrops = true;
	@Slider(title = "Position X (%)", category = "HUD", min = 0, max = 100, step = 1)
	public static float hudX = 1;
	@Slider(title = "Position Y (%)", category = "HUD", min = 0, max = 100, step = 1)
	public static float hudY = 30;

	// ------------------------------------------------------------ Auto mode
	@Text(title = "Mob name", category = "Auto mode", placeholder = "Automaton")
	public static String autoMob = "Automaton";
	@Slider(title = "Detect distance", category = "Auto mode", min = 4, max = 96, step = 1)
	public static float autoDetectDistance = 32;
	@Slider(title = "Merge radius", category = "Auto mode", min = 0, max = 8, step = 0.5f)
	public static float autoMergeRadius = 2.5f;
	@Slider(title = "Min hits", category = "Auto mode", min = 1, max = 20, step = 1)
	public static float autoMinHits = 1;
	@Switch(title = "Terrain aware", category = "Auto mode")
	public static boolean autoTerrain = true;
	@Switch(title = "Skip unreachable", category = "Auto mode", subcategory = "Skip rules")
	public static boolean autoSkipUnreachable = true;
	@Slider(title = "Max detour", category = "Auto mode", subcategory = "Skip rules", min = 0, max = 150, step = 1)
	public static float autoMaxDetour = 40;
	@Slider(title = "Hit weight", category = "Auto mode", subcategory = "Skip rules", min = 0, max = 3, step = 0.1f)
	public static float autoHitWeight = 1;
	@Slider(title = "Max twist", category = "Auto mode", subcategory = "Skip rules", min = 0, max = 10, step = 0.1f)
	public static float autoMaxTwist = 3;
	@Slider(title = "Max skipped share", category = "Auto mode", subcategory = "Skip rules", min = 0, max = 0.9f, step = 0.05f)
	public static float autoMaxSkipShare = 0.5f;
	@Switch(title = "Show skipped", category = "Auto mode", subcategory = "Skip rules")
	public static boolean autoKeepSkipped = true;

	public HrOneConfig() {
		super("hollowroutes-oneconfig.json", "Hollow Routes", Category.HYPIXEL);
	}
}
