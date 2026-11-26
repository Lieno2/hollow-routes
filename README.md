# Hollow Routes (Fabric 26.2, client-side)

Waypoint routes for Hypixel SkyBlock. There are two kinds:
- **Dynamic** (default): stored *relative to the block you stand on*, so one route works in every Crystal Hollows
  lobby even though the structures move.
- **Static**: fixed world coordinates, for places that never move (Dwarven Mines, the End, routes imported from other mods).

Purely visual: it draws boxes, lines and text, and never moves or clicks for you.

**Install:** put `hollow-routes-1.4.0.jar` + Fabric API (0.161.0+26.2 or newer) in `.minecraft/mods`.
OneConfig is optional. If it's installed, Hollow Routes also gets a page in the OneConfig menu (category Hypixel).

## Record a route once
1. Stand on a recognisable block inside the structure. This will be the **anchor**.
2. `/hr record automaton1`: the anchor shows in green.
3. Walk the route:
   - `/hr add [label]` adds a **step** (the path you follow, in order)
   - `/hr addstatic [label]` adds a **static ★ waypoint** (always visible and not part of the step order, e.g. a chest or a mob spawn)
   - `/hr undo` removes the last point
4. `/hr save` (or `/hr cancel`)

For a static route use `/hr record <name> absolute`. Waypoints are then stored as world coordinates and no anchor is needed.

## Use it in any lobby
**Automatically:** when you record a route (or start auto mode), the mod saves a *fingerprint* of the blocks around
the anchor. In a new lobby it searches the loaded chunks for that pattern in all 4 rotations, then places the route
by itself and tells you how well it matched. Only chunk sections that contain the fingerprint's rare "key" block are
scanned, so it's cheap, and it retries every few seconds as chunks load. Routes made before 1.4: load one once on
its anchor and run `/hr anchor capture`.

**By hand:**
1. Stand on the same anchor block.
2. `/hr load automaton1` (add `90`, `180` or `270` if the structure is turned).
3. Follow the **cyan** box. Yellow is the next step, and later steps fade out (progressive).
   The route advances when you get within the reach radius. The action bar shows step, label and distance.

## Auto mode: build a route from where mobs actually spawn
1. Stand on your anchor block in the Precursor Remnants.
2. `/hr auto start automaton1`
3. Stay around while Automatons spawn. Each **new** spawn near you puts an orange box on the block it spawned on.
   Spawns at the same spot add up (`×3`). `/hr auto undo` removes a wrong one.
4. `/hr auto stop`: the mod works out the shortest walking route through all spawn points, starting from the anchor,
   then saves and loads it. The action bar shows progress while it builds.

Details:
- Spawn points are stored relative to the anchor, like everything else. Run `/hr auto start automaton1` again in
  another lobby (on the same anchor) to keep adding spawns. Points are saved after every detection, so changing lobby loses nothing.
- **What counts as a spawn:** a mob you haven't seen yet this session whose name tag contains the mob name (default
  `Automaton`) and which first appears within the *detect distance* (default 32 blocks). Mobs already around when you
  start are ignored, and so are mobs that leave view and come back. If mobs walking into view get picked up, lower the detect distance.
- **Terrain aware** (on by default): distances between points are real walking paths over the blocks your client has
  loaded (walls, 1-block jumps, drops up to 4). Pairs it can't connect (unloaded chunks, needs mining) fall back to
  straight-line distance × 1.4. The ordering is exact up to 15 points and near-optimal above that.
- `/hr auto rebuild` re-orders the loaded route from its spawn data (e.g. after changing Min hits or Loop).
- `/hr auto mob <name>` tracks a different mob (e.g. `Goblin`, `Key Guardian`).
- It only watches entities and draws boxes. It never moves, aims or clicks.

| Auto setting | What it does |
|---|---|
| Mob name | part of the name tag to match (not case sensitive) |
| Detect distance | ignore mobs first seen further than this (4–96) |
| Merge radius | spawns this close count as the same point (0–8) |
| Min hits | a point needs this many spawns to go into the route (1–20) |
| Terrain aware | real walking distance vs straight line |

### Skip rules (weighting)
When the route is built, spawn points that aren't worth the walk are dropped. The worst one goes first, and the route is re-ordered after each removal:
- **Unreachable**: no walking path to any other point.
- **Max detour** (default 40 blocks): the point adds more than this to the lap. The allowance scales with how often
  mobs spawn there: `max detour × (hits ÷ median hits) ^ hit weight`. With hit weight 1, a spot with twice the spawns may cost twice the detour.
- **Max twist** (default 3×): the walking path to it is more than 3× the straight line (behind walls, up long stairs, around pits).
- **Max skipped %** (default 50%): never drops more than this share of the points.

Skipped points stay as faded grey ✕ markers with the reason, e.g. `skipped ×1: detour +56 blocks`.
To put one back, open the editor and press **Step ⇄ Static**. `/hr auto rebuild` re-applies the rules with new settings.

`/hr auto start <name> absolute` collects spawns as fixed coordinates, for islands that never move (e.g. Zealots in the End).

## Smart routing (`/hr menu` → Smart routing)
- **Advance on kill:** when the mob on the current waypoint dies (within the kill radius), the route moves on, even if you're fighting from a distance.
- **Wait for kill:** walking onto a waypoint doesn't advance while its mob is still alive. The waypoint shows **KILL IT**.
- **Respawn timers:** when a mob dies at a waypoint, the waypoint shows a countdown. Respawn times are *learned*
  (time from a kill to the next spawn at the same point) and saved with the route.
- **Smart order:** instead of the fixed order, the next waypoint is the one that's close and has its mob up, or about
  to be up when you arrive. The "steps ahead" preview shows the predicted order. *Wait weight* sets how much waiting
  counts against a waypoint, and *travel speed* is your speed for the estimates.
- **Skip occupied:** if another real player stands on the current waypoint for a moment, it's skipped. Hypixel NPCs are ignored.
- **Walking path:** draws the real path (pathfinding: around walls, jumps, drops) from you to the current waypoint,
  re-planned when you leave it. If no path is found, the straight tracer is shown instead.
- **Armor-stand mobs:** also track mobs that are only an armor stand (e.g. fishing hotspots), for auto mode, timers and kill counts.

All of these use the mob name from the Auto mode page (default `Automaton`).

## HUD & keys
- A small HUD shows the route, step, lap time (current, last, best), kills and kills/hour, the learned respawn time,
  auto mode and anchor search progress, and the top drops counted from `RARE DROP!` messages. Position, drops and
  "only with route" are in `/hr menu` → HUD & keys. `/hr stats reset` clears it.
- **Keybinds** (unbound by default, Options → Controls → Key Binds → Hollow Routes): next / previous waypoint,
  pause / resume, open settings, open editor, find anchor now.

## Editor: `/hr edit [name]` or `/hr menu` → Routes & editor
- **Map** (left): top-down view, north up. Steps run from cyan to yellow, ★ static points are purple, skipped points
  grey, the anchor green and you red. Click a point to select it, scroll to zoom.
- **List** (middle): every point with its offset and label. Click to select, scroll to move through the list.
- **Buttons**: ▲/▼ reorder, Step ⇄ Static, Delete, label field, X/Y/Z ±1 nudges, **Move here** / **Insert here**
  (uses your position), **Optimize order** (shortest straight-line loop), Undo, Save, Close.
- If the route is currently loaded, the world stays visible behind the editor. Every change shows up live, and the
  selected point gets a pulsing magenta pillar. Close without saving to throw the changes away.

## Import / export (other mods)
`/hr export <name> [hollowroutes|coleweight|skytils|skyblocker]` copies the route to the clipboard.
`/hr import <name> [static|here|offsets]` reads whatever is on the clipboard and detects the format:

| Format | Example |
|---|---|
| Hollow Routes | our own JSON (dynamic or static) |
| ColeWeight | `[{"x":..,"y":..,"z":..,"r":0,"g":1,"b":0,"options":{"name":1}}]` |
| Skytils | `<Skytils-Waypoint-Data>(V1):…` or the older plain base64 |
| Skyblocker | `[Skyblocker-Waypoint-Data-V1]…` and the legacy ordered format |

Import modes:
- `static`: fixed coordinates.
- `here`: turns it into a dynamic route anchored on your block. Use this when someone shared coordinates from their lobby and you're standing on the matching spot.
- `offsets`: the numbers are already relative to an anchor.

With no mode, routes with negative numbers import as `offsets` and everything else as `static`.
Numbered waypoints become steps, and named ones become ★ static points.

Exporting a dynamic route to another mod needs the route loaded, because other mods only understand this lobby's real coordinates.

## Settings: `/hr menu`
| Setting | What it does |
|---|---|
| Mode | **Step by step**, or **Show all** (every waypoint at once, no progression) |
| Steps ahead | how many upcoming steps to draw (0–20) |
| Reach radius | distance that counts as "reached" (0.5–10) |
| Progressive fade | steps further ahead are fainter and smaller |
| Loop route | go back to step 1 after the last step |
| Sound | ping on each step |
| Anchor as step #1 | include the anchor itself as the first step, or skip it |
| Anchor marker | show or hide the green anchor box |
| Static waypoints / Labels / Path lines / Tracer | display toggles |

Settings are saved in `config/hollowroutes.json`. Routes are saved in `config/hollowroutes/<name>.json`.

## Commands
Commands only show up while they make sense: `/hr add`, `/hr save` and the other recording commands while recording;
`/hr next`, `/hr goto` and the other route commands while a route is loaded.

- Always: `/hr help`, `/hr menu`, `/hr routes`, `/hr edit [name]`, `/hr anchor find [name]`, `/hr anchor auto <name|last|off>`,
  `/hr smart|killadvance|hud <true|false>`, `/hr stats reset`, `/hr list`, `/hr info|delete|export|import <name>`, `/hr mode steps|all`,
  `/hr ahead <n>`, `/hr radius <b>`, `/hr loop|sound|progressive|anchorstep|showanchor|showstatic <true|false>`
- Idle: `/hr record <name> [absolute]`, `/hr load <name> [rotation]`, `/hr auto start <name> [absolute]`
- Auto mode running: `/hr auto stop`, `/hr auto undo`, `/hr auto cancel` (also `/hr auto status`, `/hr auto mob <name>` any time)
- Auto route loaded: `/hr auto rebuild`
- Recording: `/hr add [label]`, `/hr addstatic [label]`, `/hr undo`, `/hr save`, `/hr cancel`
- Route loaded: `/hr stop`, `/hr pause`, `/hr anchor capture`; in step mode also `/hr next`, `/hr prev`, `/hr goto <n>`, `/hr nearest`, `/hr restart`

A loaded route clears automatically when you change lobby.

## Build
`./gradlew build` → `build/libs/hollow-routes-1.4.0.jar`
