package dev.hollowroutes;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import dev.hollowroutes.auto.AutoMode;
import dev.hollowroutes.anchor.AnchorService;

import java.io.IOException;
import java.util.List;
import java.util.function.Predicate;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

/**
 * /hr commands. Sub-commands only exist while they make sense (Brigadier
 * "requires"): e.g. /hr next only while a route is loaded, /hr add only while
 * recording. Tab-completion is refreshed whenever that state changes.
 */
public final class RouteCommands {
	private static final SuggestionProvider<FabricClientCommandSource> ROUTES =
		(ctx, b) -> SharedSuggestionProvider.suggest(Route.list(), b);

	private static final Predicate<FabricClientCommandSource> RECORDING = s -> RouteState.isRecording();
	/** Not recording and auto mode not running. */
	private static final Predicate<FabricClientCommandSource> NOT_RECORDING = s -> !RouteState.isRecording() && !AutoMode.isActive();
	private static final Predicate<FabricClientCommandSource> AUTO_COLLECTING = s -> AutoMode.isCollecting();
	private static final Predicate<FabricClientCommandSource> AUTO_ACTIVE = s -> AutoMode.isActive();
	private static final Predicate<FabricClientCommandSource> CAN_REBUILD =
		s -> !AutoMode.isActive() && !RouteState.isRecording() && RouteState.hasRoute() && !RouteState.active.spawns.isEmpty();
	private static final Predicate<FabricClientCommandSource> HAS_ROUTE = s -> RouteState.hasRoute();
	private static final Predicate<FabricClientCommandSource> STEPPING =
		s -> RouteState.hasRoute() && Settings.get().mode == Settings.MODE_STEPS && !RouteState.steps.isEmpty();

	private RouteCommands() {}

	public static void register(CommandDispatcher<FabricClientCommandSource> d) {
		LiteralArgumentBuilder<FabricClientCommandSource> root = literal("hr")
			.executes(RouteCommands::help)
			.then(literal("help").executes(RouteCommands::help))
			.then(literal("menu").executes(RouteCommands::menu))
			.then(literal("routes").executes(c -> {
				HollowRoutes.openScreenNextTick(new RoutesScreen(null));
				return 1;
			}))
			.then(literal("edit")
				.executes(c -> {
					if (!RouteState.hasRoute()) return err(c, "No route loaded. Use /hr edit <name> or /hr routes.");
					HollowRoutes.openScreenNextTick(new RouteEditorScreen(null, RouteState.active));
					return 1;
				})
				.then(argument("name", StringArgumentType.word()).suggests(ROUTES).executes(c -> {
					String name = StringArgumentType.getString(c, "name");
					try {
						Route r = RouteState.hasRoute() && RouteState.active.name.equals(name) ? RouteState.active : Route.load(name);
						if (r == null) return err(c, "No route named '" + name + "'.");
						HollowRoutes.openScreenNextTick(new RouteEditorScreen(null, r));
						return 1;
					} catch (Exception e) {
						return err(c, "Could not read route: " + e.getMessage());
					}
				})))
			.then(literal("settings").executes(RouteCommands::menu))

			// ---------- anchor finder
			.then(literal("anchor")
				.then(literal("capture").requires(s0 -> RouteState.hasRoute() && !RouteState.active.absolute).executes(c -> {
					String m = AnchorService.captureActive(c.getSource().getClient());
					return m.startsWith("§c") ? err(c, m.substring(2)) : ok(c, m);
				}))
				.then(literal("find")
					.executes(c -> anchorFind(c, RouteState.hasRoute() ? RouteState.active.name : Settings.get().lastRoute))
					.then(argument("name", StringArgumentType.word()).suggests(ROUTES)
						.executes(c -> anchorFind(c, StringArgumentType.getString(c, "name")))))
				.then(literal("auto")
					.then(literal("off").executes(c -> set(c, s -> s.anchorAutoFind = false, "Automatic anchor finding §coff§r.")))
					.then(literal("last").executes(c -> set(c, s -> { s.anchorAutoFind = true; s.anchorAutoRoute = ""; },
						"Automatic anchor finding §aon§r for the last route you loaded.")))
					.then(argument("name", StringArgumentType.word()).suggests(ROUTES)
						.executes(c -> set(c, s -> { s.anchorAutoFind = true; s.anchorAutoRoute = StringArgumentType.getString(c, "name"); },
							"In new lobbies I'll look for the anchor of §b" + StringArgumentType.getString(c, "name") + "§r and place it.")))))

			// ---------- route control
			.then(literal("pause").requires(HAS_ROUTE).executes(c -> {
				RouteState.paused = !RouteState.paused;
				return ok(c, RouteState.paused ? "Route §6paused§r." : "Route §aresumed§r.");
			}))
			.then(literal("stats").then(literal("reset").executes(c -> {
				dev.hollowroutes.hud.SessionStats.reset();
				return ok(c, "Session stats reset.");
			})))
			.then(toggle("smart", "Smart order (respawn timers)", (s, v) -> s.smartOrder = v))
			.then(toggle("killadvance", "Advance on kill", (s, v) -> s.advanceOnKill = v))
			.then(toggle("hud", "Stats HUD", (s, v) -> s.hudEnabled = v))

			// ---------- auto mode
			.then(literal("auto")
				.then(literal("start").requires(NOT_RECORDING).then(argument("name", StringArgumentType.word()).suggests(ROUTES)
					.executes(c -> autoStart(c, StringArgumentType.getString(c, "name"), false))
					.then(literal("absolute").executes(c -> autoStart(c, StringArgumentType.getString(c, "name"), true)))))
				.then(literal("stop").requires(AUTO_COLLECTING).executes(c -> {
					String e = AutoMode.stop(c.getSource().getClient());
					return e != null ? err(c, e) : ok(c, "Stopped collecting — building the route…");
				}))
				.then(literal("undo").requires(AUTO_COLLECTING).executes(c -> ok(c, AutoMode.undo())))
				.then(literal("cancel").requires(AUTO_ACTIVE).executes(c -> {
					boolean collecting = AutoMode.isCollecting();
					AutoMode.cancel();
					return ok(c, collecting
						? "Auto mode stopped without building. Spawn points stay saved — /hr auto start " + AutoMode.route().name + " continues."
						: "Route building cancelled.");
				}))
				.then(literal("status").executes(c -> ok(c, AutoMode.status())))
				.then(literal("rebuild").requires(CAN_REBUILD).executes(c -> {
					String e = AutoMode.rebuild(c.getSource().getClient());
					return e != null ? err(c, e) : ok(c, "Rebuilding §b" + RouteState.active.name + "§r from its spawn data…");
				}))
				.then(literal("mob").then(argument("name", StringArgumentType.greedyString())
					.suggests((ctx, b) -> SharedSuggestionProvider.suggest(List.of("Automaton", "Sludge", "Goblin", "Team Treasurite", "Key Guardian"), b))
					.executes(c -> set(c, s -> s.autoMob = StringArgumentType.getString(c, "name"),
						"Auto mode now watches for §e" + StringArgumentType.getString(c, "name") + "§r.")))))

			// ---------- recording
			.then(literal("record").requires(NOT_RECORDING).then(argument("name", StringArgumentType.word())
				.executes(c -> record(c, StringArgumentType.getString(c, "name"), false))
				.then(literal("absolute").executes(c -> record(c, StringArgumentType.getString(c, "name"), true)))))
			.then(literal("add").requires(RECORDING)
				.executes(c -> add(c, "", false))
				.then(argument("label", StringArgumentType.greedyString())
					.executes(c -> add(c, StringArgumentType.getString(c, "label"), false))))
			.then(literal("addstatic").requires(RECORDING)
				.executes(c -> add(c, "", true))
				.then(argument("label", StringArgumentType.greedyString())
					.executes(c -> add(c, StringArgumentType.getString(c, "label"), true))))
			.then(literal("undo").requires(RECORDING).executes(RouteCommands::undo))
			.then(literal("save").requires(RECORDING).executes(RouteCommands::save))
			.then(literal("cancel").requires(RECORDING).executes(c -> {
				int n = RouteState.recording.points.size();
				RouteState.stopRecording();
				return ok(c, "Recording cancelled (" + n + " points discarded).");
			}))

			// ---------- playing
			.then(literal("load").requires(NOT_RECORDING).then(argument("name", StringArgumentType.word()).suggests(ROUTES)
				.executes(c -> load(c, StringArgumentType.getString(c, "name"), 0))
				.then(argument("rotation", IntegerArgumentType.integer(0, 270))
					.suggests((ctx, b) -> SharedSuggestionProvider.suggest(List.of("0", "90", "180", "270"), b))
					.executes(c -> load(c, StringArgumentType.getString(c, "name"), IntegerArgumentType.getInteger(c, "rotation"))))))
			.then(literal("stop").requires(HAS_ROUTE).executes(c -> {
				String name = RouteState.active.name;
				RouteState.stop();
				return ok(c, "Stopped route §b" + name + "§r.");
			}))
			.then(literal("next").requires(STEPPING).executes(c -> step(c, RouteState.step + 1)))
			.then(literal("prev").requires(STEPPING).executes(c -> step(c, RouteState.step - 1)))
			.then(literal("restart").requires(STEPPING).executes(c -> {
				RouteState.setStep(0);
				RouteState.laps = 0;
				return ok(c, "Back to step 1.");
			}))
			.then(literal("goto").requires(STEPPING).then(argument("step", IntegerArgumentType.integer(1))
				.executes(c -> step(c, IntegerArgumentType.getInteger(c, "step") - 1))))
			.then(literal("nearest").requires(STEPPING).executes(c -> {
				RouteState.setStep(RouteState.nearestStepIndex(c.getSource().getPlayer().position()));
				return ok(c, "Jumped to nearest step " + (RouteState.step + 1) + ".");
			}))

			// ---------- management
			.then(literal("list").executes(RouteCommands::list))
			.then(literal("info").then(argument("name", StringArgumentType.word()).suggests(ROUTES)
				.executes(c -> info(c, StringArgumentType.getString(c, "name")))))
			.then(literal("delete").then(argument("name", StringArgumentType.word()).suggests(ROUTES)
				.executes(c -> delete(c, StringArgumentType.getString(c, "name")))))
			.then(literal("export").then(argument("name", StringArgumentType.word()).suggests(ROUTES)
				.executes(c -> export(c, StringArgumentType.getString(c, "name"), "hollowroutes"))
				.then(argument("format", StringArgumentType.word())
					.suggests((ctx, b) -> SharedSuggestionProvider.suggest(WaypointFormats.EXPORT_FORMATS, b))
					.executes(c -> export(c, StringArgumentType.getString(c, "name"), StringArgumentType.getString(c, "format"))))))
			.then(literal("import").then(argument("name", StringArgumentType.word())
				.executes(c -> importRoute(c, StringArgumentType.getString(c, "name"), "auto"))
				.then(literal("static").executes(c -> importRoute(c, StringArgumentType.getString(c, "name"), "static")))
				.then(literal("here").executes(c -> importRoute(c, StringArgumentType.getString(c, "name"), "here")))
				.then(literal("offsets").executes(c -> importRoute(c, StringArgumentType.getString(c, "name"), "offsets")))))

			// ---------- quick settings (everything is also in /hr menu)
			.then(literal("mode")
				.then(literal("steps").executes(c -> mode(c, Settings.MODE_STEPS)))
				.then(literal("all").executes(c -> mode(c, Settings.MODE_ALL))))
			.then(literal("radius").then(argument("blocks", DoubleArgumentType.doubleArg(0.5, 10))
				.executes(c -> set(c, s -> s.reachRadius = DoubleArgumentType.getDouble(c, "blocks"),
					"Reach radius: " + DoubleArgumentType.getDouble(c, "blocks") + " blocks."))))
			.then(literal("ahead").then(argument("count", IntegerArgumentType.integer(0, 20))
				.executes(c -> set(c, s -> s.visibleAhead = IntegerArgumentType.getInteger(c, "count"),
					"Showing " + IntegerArgumentType.getInteger(c, "count") + " steps ahead."))))
			.then(toggle("loop", "Looping", (s, v) -> s.loop = v))
			.then(toggle("sound", "Sound", (s, v) -> s.sound = v))
			.then(toggle("progressive", "Progressive fade", (s, v) -> s.progressive = v))
			.then(toggle("anchorstep", "Anchor as step #1", (s, v) -> s.anchorAsStep = v))
			.then(toggle("showanchor", "Anchor marker", (s, v) -> s.showAnchor = v))
			.then(toggle("showstatic", "Static waypoints", (s, v) -> s.showStatic = v));

		d.register(root);
	}

	private interface BoolSetter { void set(Settings s, boolean v); }

	private static LiteralArgumentBuilder<FabricClientCommandSource> toggle(String name, String what, BoolSetter setter) {
		return literal(name).then(argument("on", BoolArgumentType.bool()).executes(c -> {
			boolean v = BoolArgumentType.getBool(c, "on");
			return set(c, s -> setter.set(s, v), what + " " + (v ? "§aon" : "§coff") + "§r.");
		}));
	}

	private static int set(CommandContext<FabricClientCommandSource> c, java.util.function.Consumer<Settings> change, String message) {
		change.accept(Settings.get());
		Settings.save();
		HollowRoutes.onSettingsChanged();
		return ok(c, message);
	}

	// ------------------------------------------------------------------ handlers

	private static BlockPos feet(CommandContext<FabricClientCommandSource> c) {
		return c.getSource().getPlayer().blockPosition();
	}

	private static int menu(CommandContext<FabricClientCommandSource> c) {
		HollowRoutes.openScreenNextTick(new SettingsScreen(null));
		return 1;
	}

	private static int mode(CommandContext<FabricClientCommandSource> c, int mode) {
		return set(c, s -> s.mode = mode, mode == Settings.MODE_ALL
			? "Mode: §eshow all§r (every waypoint visible, no progression)."
			: "Mode: §estep by step§r.");
	}

	private static int anchorFind(CommandContext<FabricClientCommandSource> c, String name) {
		if (name == null || name.isBlank()) return err(c, "Which route? /hr anchor find <name>");
		if (RouteState.isRecording() || AutoMode.isActive()) return err(c, "Busy recording / in auto mode.");
		try {
			Route r = Route.load(name);
			if (r == null) return err(c, "No route named '" + name + "'.");
			String e = AnchorService.findNow(c.getSource().getClient(), r);
			if (e != null) return err(c, e);
			if (RouteState.hasRoute() && RouteState.active.name.equals(name)) RouteState.stop();
			return ok(c, "Searching nearby chunks for the anchor of §b" + name + "§r…");
		} catch (Exception e) {
			return err(c, "Could not read route: " + e.getMessage());
		}
	}

	private static int autoStart(CommandContext<FabricClientCommandSource> c, String name, boolean absolute) {
		if (!Route.validName(name)) return err(c, "Name may only use letters, digits, _ and - (max 48).");
		if (Settings.get().autoMob.isEmpty()) return err(c, "Set a mob first: /hr auto mob <name>.");
		String started = AutoMode.start(c.getSource().getClient(), name, feet(c), absolute);
		if (started == null) return err(c, "'" + name + "' is " + (absolute ? "a dynamic" : "a static") + " route; "
			+ (absolute ? "drop" : "add") + " 'absolute' to continue it.");
		return ok(c, started
			+ "\n Stay around and let mobs spawn. §e/hr auto undo§r removes a wrong one, §e/hr auto stop§r builds the route.");
	}

	private static int record(CommandContext<FabricClientCommandSource> c, String name, boolean absolute) {
		if (!Route.validName(name)) return err(c, "Name may only use letters, digits, _ and - (max 48).");
		if (Route.list().contains(name)) {
			c.getSource().sendFeedback(Component.literal("§3[HR] §eNote: a route called '" + name + "' exists; saving will overwrite it."));
		}
		BlockPos a = absolute ? BlockPos.ZERO : feet(c);
		RouteState.startRecording(name, a, c.getSource().getLevel());
		RouteState.recording.absolute = absolute;
		if (!absolute) RouteState.recording.fingerprint = AnchorService.capture(c.getSource().getLevel(), a, 0);
		return ok(c, (absolute ? "Recording static route §b" + name + "§r (fixed world coordinates, no anchor).\n"
				: "Recording §b" + name + "§r. Anchor = your block " + fmt(a) + ".\n")
			+ " §e/hr add [label]§r adds a step, §e/hr addstatic [label]§r a static marker, then §e/hr save§r.");
	}

	private static int add(CommandContext<FabricClientCommandSource> c, String label, boolean fixed) {
		Route r = RouteState.recording;
		BlockPos p = feet(c);
		BlockPos a = RouteState.recordAnchor;
		if (!fixed && p.equals(a) && r.stepCount() == 0 && !Settings.get().anchorAsStep) {
			c.getSource().sendFeedback(Component.literal("§3[HR] §7Tip: /hr anchorstep true makes the anchor step #1 automatically."));
		}
		if (!r.points.isEmpty()) {
			Route.Point last = r.points.getLast();
			if (last.x == p.getX() - a.getX() && last.y == p.getY() - a.getY() && last.z == p.getZ() - a.getZ()) {
				return err(c, "You're on the same block as the last point.");
			}
		}
		r.points.add(new Route.Point(p.getX() - a.getX(), p.getY() - a.getY(), p.getZ() - a.getZ(), label, fixed));
		String kind = fixed ? "§dstatic ★" + r.staticCount() : "§estep #" + r.stepCount();
		return ok(c, "Added " + kind + "§r at offset " + off(p.subtract(a)) + (label.isEmpty() ? "" : " §7(" + label + ")"));
	}

	private static int undo(CommandContext<FabricClientCommandSource> c) {
		Route r = RouteState.recording;
		if (r.points.isEmpty()) return err(c, "Nothing to undo.");
		Route.Point p = r.points.removeLast();
		return ok(c, "Removed last " + (p.fixed ? "static point" : "step") + ". " + r.points.size() + " points left.");
	}

	private static int save(CommandContext<FabricClientCommandSource> c) {
		Route r = RouteState.recording;
		if (r.points.isEmpty()) return err(c, "Route has no points yet — use /hr add or /hr addstatic.");
		try {
			r.save();
		} catch (IOException e) {
			return err(c, "Could not save: " + e.getMessage());
		}
		RouteState.stopRecording();
		return ok(c, "Saved §b" + r.name + "§r (" + r.stepCount() + " steps, " + r.staticCount() + " static). Load it with §e/hr load " + r.name);
	}

	private static int load(CommandContext<FabricClientCommandSource> c, String name, int rotation) {
		if (rotation % 90 != 0) return err(c, "Rotation must be 0, 90, 180 or 270.");
		if (!Route.validName(name)) return err(c, "Invalid route name.");
		Route r;
		try {
			r = Route.load(name);
		} catch (Exception e) {
			return err(c, "Could not read route '" + name + "': " + e.getMessage());
		}
		if (r == null) return err(c, "No route named '" + name + "'. See /hr list.");
		if (r.points.isEmpty()) return err(c, "Route '" + name + "' has no waypoints" + (r.spawns.isEmpty() ? "." : " yet — /hr auto start " + name + " to continue collecting."));
		if (r.absolute) {
			RouteState.start(r, BlockPos.ZERO, 0, c.getSource().getLevel());
			return ok(c, "Loaded static route §b" + name + "§r (" + RouteState.steps.size() + " steps, " + RouteState.statics.size()
				+ " static, fixed coordinates" + (rotation != 0 ? "; rotation ignored" : "") + ").");
		}
		BlockPos a = feet(c);
		RouteState.start(r, a, rotation, c.getSource().getLevel());
		return ok(c, "Loaded §b" + name + "§r (" + RouteState.steps.size() + " steps, " + RouteState.statics.size()
			+ " static) anchored at " + fmt(a) + (rotation != 0 ? ", rotated " + rotation + "°" : "")
			+ (Settings.get().mode == Settings.MODE_STEPS && !RouteState.steps.isEmpty() ? ". Go to the §bcyan§r box." : "."));
	}

	private static int step(CommandContext<FabricClientCommandSource> c, int s) {
		int n = RouteState.steps.size();
		if (s < 0 || s >= n) {
			if (!Settings.get().loop) return err(c, "Step must be between 1 and " + n + ".");
			s = Math.floorMod(s, n);
		}
		RouteState.setStep(s);
		return ok(c, "Now on step " + (RouteState.step + 1) + "/" + n + ".");
	}

	private static int list(CommandContext<FabricClientCommandSource> c) {
		List<String> names = Route.list();
		if (names.isEmpty()) return ok(c, "No routes yet. Record one with /hr record <name>.");
		return ok(c, "Routes (" + names.size() + "): §b" + String.join("§r, §b", names));
	}

	private static int info(CommandContext<FabricClientCommandSource> c, String name) {
		try {
			Route r = Route.load(name);
			if (r == null) return err(c, "No route named '" + name + "'.");
			StringBuilder sb = new StringBuilder("§b" + name + "§r — " + r.stepCount() + " steps, " + r.staticCount() + " static");
			int s = 0, f = 0;
			for (Route.Point p : r.points) {
				sb.append("\n ").append(p.fixed ? "§d★" + (++f) : "§e#" + (++s)).append("§r ")
					.append(p.x).append(' ').append(p.y).append(' ').append(p.z);
				if (p.label != null && !p.label.isEmpty()) sb.append(" §7").append(p.label);
			}
			return ok(c, sb.toString());
		} catch (Exception e) {
			return err(c, "Could not read route: " + e.getMessage());
		}
	}

	private static int delete(CommandContext<FabricClientCommandSource> c, String name) {
		try {
			if (!Route.delete(name)) return err(c, "No route named '" + name + "'.");
			if (RouteState.hasRoute() && RouteState.active.name.equals(name)) RouteState.stop();
			return ok(c, "Deleted " + name + ".");
		} catch (IOException e) {
			return err(c, e.getMessage());
		}
	}

	private static int export(CommandContext<FabricClientCommandSource> c, String name, String format) {
		format = format.toLowerCase(java.util.Locale.ROOT);
		if (!WaypointFormats.EXPORT_FORMATS.contains(format)) return err(c, "Format must be one of: " + String.join(", ", WaypointFormats.EXPORT_FORMATS));
		Route r;
		try {
			r = Route.load(name);
		} catch (Exception e) {
			return err(c, e.getMessage());
		}
		if (r == null) return err(c, "No route named '" + name + "'.");
		String out;
		if (format.equals("hollowroutes")) {
			out = r.toJson();
		} else {
			// other mods only know real world coordinates
			BlockPos anchor;
			int rot;
			if (r.absolute) {
				anchor = BlockPos.ZERO;
				rot = 0;
			} else if (RouteState.hasRoute() && RouteState.active.name.equals(name)) {
				anchor = RouteState.anchor;
				rot = RouteState.rotation;
			} else {
				return err(c, "'" + name + "' is a dynamic route. Load it first (stand on its anchor, /hr load " + name
					+ ") so it can be exported with this lobby's real coordinates.");
			}
			List<WaypointFormats.Wp> pts = new java.util.ArrayList<>();
			int i = 0;
			for (Route.Point p : r.points) {
				if (p.fixed) continue;
				BlockPos w = Route.toWorld(anchor, p, rot).below(); // highlighted block = one below feet
				pts.add(new WaypointFormats.Wp(w.getX(), w.getY(), w.getZ(), String.valueOf(++i)));
			}
			if (pts.isEmpty()) return err(c, "Route has no steps to export.");
			String island = r.island == null ? "crystal_hollows" : r.island;
			out = switch (format) {
				case "coleweight" -> WaypointFormats.toColeweight(pts);
				case "skytils" -> WaypointFormats.toSkytils(pts, name, island);
				default -> WaypointFormats.toSkyblocker(pts, name, island, true);
			};
		}
		c.getSource().getClient().keyboardHandler.setClipboard(out);
		return ok(c, "Copied §b" + name + "§r to clipboard as §e" + format + "§r"
			+ (format.equals("hollowroutes") ? ". Others can use /hr import <name>." : " (" + (r.absolute ? "fixed" : "this lobby's") + " coordinates)."));
	}

	/**
	 * mode: static  = keep as fixed world coordinates
	 *       here    = make it dynamic, anchored at the block you stand on now (data is this lobby's coordinates)
	 *       offsets = numbers are already offsets from an anchor (dynamic, anchored when you /hr load)
	 *       auto    = offsets if any coordinate is negative (can't be a world position on Hypixel islands), else static
	 */
	private static int importRoute(CommandContext<FabricClientCommandSource> c, String name, String mode) {
		if (!Route.validName(name)) return err(c, "Name may only use letters, digits, _ and -.");
		String clip = c.getSource().getClient().keyboardHandler.getClipboard();
		boolean existed = Route.list().contains(name);
		try {
			WaypointFormats.Parsed parsed = WaypointFormats.parse(clip);
			Route r;
			String from;
			if (parsed == null) {
				r = Route.fromJson(clip);
				if (r.points.isEmpty() && r.spawns.isEmpty()) return err(c, "That route has no points.");
				from = "Hollow Routes";
			} else {
				r = new Route(name);
				r.island = parsed.island();
				r.description = "Imported from " + parsed.format() + (parsed.group() != null ? " (" + parsed.group() + ")" : "");
				if (mode.equals("auto")) {
					boolean negative = parsed.points().stream().anyMatch(w -> w.x() < 0 || w.z() < 0 || w.y() < 0);
					mode = negative ? "offsets" : "static";
				}
				BlockPos origin = mode.equals("here") ? feet(c) : BlockPos.ZERO;
				r.absolute = mode.equals("static");
				for (WaypointFormats.Wp w : parsed.points()) {
					// external = block you stand on; we store the feet block (one up)
					// offsets: anchor and points shift up together, so the difference stays the same
					int up = mode.equals("offsets") ? 0 : 1;
					int x = w.x() - origin.getX(), y = w.y() + up - origin.getY(), z = w.z() - origin.getZ();
					String label = parsed.ordered() && w.name().matches("\\d+") ? "" : w.name();
					r.points.add(new Route.Point(x, y, z, label, !parsed.ordered()));
				}
				from = parsed.format();
			}
			r.name = name;
			r.save();
			return ok(c, (existed ? "Overwrote" : "Imported") + " §b" + name + "§r from §e" + from + "§r ("
				+ r.stepCount() + " steps, " + r.staticCount() + " static"
				+ (parsed == null ? "" : switch (mode) {
					case "here" -> ", dynamic, anchored to your block";
					case "offsets" -> ", dynamic offsets — stand on the anchor and /hr load";
					default -> ", static fixed coordinates — use '/hr import " + name + " offsets' if they're relative";
				}) + "). /hr load " + name);
		} catch (Exception e) {
			return err(c, "Clipboard doesn't contain a route I understand (Hollow Routes, ColeWeight, Skytils or Skyblocker).");
		}
	}

	private static int help(CommandContext<FabricClientCommandSource> c) {
		String state = AutoMode.isActive() ? "§6" + AutoMode.status()
			: RouteState.isRecording() ? "§cRecording '" + RouteState.recording.name + "' (" + RouteState.recording.points.size() + " pts)"
			: RouteState.hasRoute() ? "§aRoute '" + RouteState.active.name + "' loaded"
			: "§7Idle";
		return ok(c, String.join("\n",
			"§lHollow Routes§r — " + state,
			"§e/hr menu§r  settings, §e/hr routes§r  route list, §e/hr edit [name]§r  editor with map",
			"§e/hr auto start <name>§r  auto mode: detect mob spawns around the anchor, §e/hr auto stop§r builds the route",
			" also §e/hr auto undo§r, §e/hr auto cancel§r, §e/hr auto status§r, §e/hr auto rebuild§r, §e/hr auto mob <name>",
			"§e/hr record <name>§r  start recording (your block = anchor)",
			" while recording: §e/hr add [label]§r, §e/hr addstatic [label]§r, §e/hr undo§r, §e/hr save§r, §e/hr cancel",
			"§e/hr load <name> [0|90|180|270]§r  stand on the anchor, then load",
			" while loaded: §e/hr next§r, §e/hr prev§r, §e/hr goto <n>§r, §e/hr nearest§r, §e/hr restart§r, §e/hr stop",
			"§e/hr anchor capture|find [name]|auto <name|last|off>§r  automatic anchor placement",
			"§e/hr pause§r, §e/hr smart|killadvance|hud <bool>§r, §e/hr stats reset",
			"§e/hr list§r / §e/hr info§r / §e/hr delete§r / §e/hr export§r / §e/hr import <name>",
			"§e/hr mode steps|all§r, §e/hr ahead <n>§r, §e/hr radius <b>§r, §e/hr sound|loop|anchorstep <bool>"));
	}

	// ------------------------------------------------------------------ helpers

	private static int ok(CommandContext<FabricClientCommandSource> c, String s) {
		c.getSource().sendFeedback(Component.literal("§3[HR] §r" + s));
		return 1;
	}

	private static int err(CommandContext<FabricClientCommandSource> c, String s) {
		c.getSource().sendError(Component.literal("[HR] " + s));
		return 0;
	}

	private static String fmt(BlockPos p) {
		return p.getX() + " " + p.getY() + " " + p.getZ();
	}

	private static String off(BlockPos p) {
		return String.format("%+d %+d %+d", p.getX(), p.getY(), p.getZ());
	}
}
