package dev.hollowroutes;

import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/** Everything that is currently going on: the active route and/or a recording. */
public final class RouteState {
	/** A resolved waypoint in world space. number = the #n shown to the player. */
	public record Wp(BlockPos pos, String label, int number, boolean anchor) {}

	public enum Reason { REACH, KILL, OCCUPIED, MANUAL }

	/** Paused: nothing is drawn and nothing advances (keybind / /hr pause). */
	public static boolean paused;
	/** Standing on the current waypoint while its mob is still alive (wait-for-kill). */
	public static boolean waitingForKill;
	private static final java.util.Set<Integer> visited = new java.util.HashSet<>();

	// ---- active route
	public static Route active;
	public static BlockPos anchor;
	public static int rotation;
	public static final List<Wp> steps = new ArrayList<>();
	public static final List<Wp> statics = new ArrayList<>();
	public static int step;
	public static int laps;
	public static boolean finished;
	private static ClientLevel activeLevel;

	// ---- recording
	public static Route recording;
	public static BlockPos recordAnchor;
	private static ClientLevel recordLevel;

	private RouteState() {}

	public static boolean hasRoute() {
		return active != null;
	}

	public static boolean isRecording() {
		return recording != null;
	}

	public static void start(Route route, BlockPos anchorPos, int rot, ClientLevel level) {
		active = route;
		anchor = anchorPos;
		rotation = rot;
		activeLevel = level;
		paused = false;
		rebuild();
		refreshCommands();
		if (!route.absolute && route.name != null) {
			Settings.get().lastRoute = route.name;
			Settings.save();
		}
		dev.hollowroutes.hud.SessionStats.routeStarted();
	}

	/** Recomputes world positions (e.g. after toggling "anchor as step"). Keeps progress where possible. */
	public static void rebuild() {
		if (active == null) return;
		boolean anchorStep = Settings.get().anchorAsStep;
		Wp prev = current();
		steps.clear();
		statics.clear();
		if (anchorStep && !active.absolute) steps.add(new Wp(anchor, "Anchor", 1, true));
		int s = 0;
		for (Route.Point p : active.points) {
			BlockPos pos = Route.toWorld(anchor, p, rotation);
			if (p.fixed) {
				statics.add(new Wp(pos, p.label, ++s, false));
			} else {
				steps.add(new Wp(pos, p.label, steps.size() + 1, false));
			}
		}
		step = 0;
		laps = 0;
		finished = false;
		visited.clear();
		dev.hollowroutes.smart.SmartRouting.reset(steps.size(), active.respawnSeconds);
		if (prev != null) {
			for (int i = 0; i < steps.size(); i++) {
				if (steps.get(i).pos().equals(prev.pos())) { step = i; break; }
			}
		}
	}

	/** Swap in an edited copy of the active route (live editor preview), keeping anchor and progress. */
	public static void replaceActive(Route r) {
		if (active == null) return;
		active = r;
		int keep = step;
		rebuild();
		if (keep < steps.size()) step = keep;
	}

	public static void stop() {
		active = null;
		anchor = null;
		steps.clear();
		statics.clear();
		activeLevel = null;
		refreshCommands();
	}

	public static void startRecording(String name, BlockPos anchorPos, ClientLevel level) {
		recording = new Route(name);
		recordAnchor = anchorPos;
		recordLevel = level;
		refreshCommands();
	}

	public static void stopRecording() {
		recording = null;
		recordAnchor = null;
		recordLevel = null;
		refreshCommands();
	}

	public static Wp current() {
		return active == null || step < 0 || step >= steps.size() ? null : steps.get(step);
	}

	public static void setStep(int s) {
		if (steps.isEmpty()) return;
		step = Math.max(0, Math.min(s, steps.size() - 1));
		finished = false;
	}

	/** Called every client tick. */
	public static void tick(Minecraft mc) {
		// New lobby / world swap → the old anchor is meaningless, drop everything.
		if (active != null && mc.level != activeLevel) {
			boolean auto = Settings.get().anchorAutoFind && active.fingerprint != null && !active.absolute;
			stop();
			msg(mc, auto ? "§eNew lobby — looking for the route's anchor automatically…"
				: "§eRoute cleared (you changed lobby). Stand on your anchor and /hr load again.");
		}
		if (recording != null && mc.level != recordLevel) {
			msg(mc, "§cRecording of '" + recording.name + "' aborted (changed lobby) — "
				+ recording.points.size() + " points lost. Use /hr save before leaving.");
			stopRecording();
		}
		if (active == null || mc.player == null) return;
		boolean overlay = !dev.hollowroutes.auto.AutoMode.isActive(); // auto mode owns the action bar while running

		Settings cfg = Settings.get();
		Vec3 feet = mc.player.position();

		if (cfg.mode == Settings.MODE_ALL || steps.isEmpty()) {
			// static display: just tell the player what's closest
			Wp near = nearest(feet);
			if (near != null && overlay) {
				mc.player.sendOverlayMessage(Component.literal("§b" + active.name + " §7| §fnearest §e#" + near.number()
					+ labelOf(near) + " §7| §a" + String.format("%.1f", dist(feet, near.pos())) + "m"));
			}
			return;
		}

		if (paused) {
			if (overlay) mc.player.sendOverlayMessage(Component.literal("§b" + active.name + " §7| §6paused §7(keybind or /hr pause)"));
			return;
		}

		double d = dist(feet, current().pos());
		waitingForKill = false;
		if (d <= cfg.reachRadius && !finished) {
			if (cfg.waitForKill && dev.hollowroutes.mobs.MobTracker.aliveNear(current().pos(), cfg.killRadius) > 0) {
				waitingForKill = true; // mob still up here: kill it first (kill-advance moves on)
			} else {
				dev.hollowroutes.smart.SmartRouting.reachedEmpty(step);
				advance(mc, Reason.REACH);
				d = dist(feet, current().pos());
			}
		}

		Wp c = current();
		if (overlay) mc.player.sendOverlayMessage(Component.literal(
			"§b" + active.name + " §7| §eStep " + c.number() + "/" + steps.size() + labelOf(c)
				+ " §7| §a" + String.format("%.1f", d) + "m"
				+ (cfg.loop && laps > 0 ? " §7| lap " + (laps + 1) : "")
				+ (waitingForKill ? " §c| kill it!" : "")
				+ (cfg.smartOrder ? " §d| smart" : "")
				+ (finished ? " §a✔" : "")));
	}

	/** Move to the next waypoint (sequential, or smart order). */
	public static void advance(Minecraft mc, Reason reason) {
		if (active == null || steps.isEmpty()) return;
		Settings cfg = Settings.get();
		visited.add(step);
		if (cfg.smartOrder && steps.size() > 1) {
			Vec3 from = mc.player != null ? mc.player.position() : Vec3.atCenterOf(current().pos());
			int next = dev.hollowroutes.smart.SmartRouting.chooseNext(step, from);
			if (visited.size() >= steps.size()) {
				visited.clear();
				laps++;
				dev.hollowroutes.hud.SessionStats.lapDone();
			}
			step = next < 0 ? 0 : next;
			ping(mc, reason == Reason.KILL ? 1.9f : 1.6f);
			return;
		}
		boolean last = step == steps.size() - 1;
		if (!last) {
			step++;
			ping(mc, reason == Reason.KILL ? 1.9f : 1.6f);
		} else if (cfg.loop) {
			step = 0;
			laps++;
			visited.clear();
			dev.hollowroutes.hud.SessionStats.lapDone();
			ping(mc, 0.7f);
		} else if (!finished) {
			finished = true;
			ping(mc, 0.5f);
			msg(mc, "§aRoute '" + active.name + "' finished. /hr goto 1 to restart.");
		}
	}

	public static void back() {
		if (active == null || steps.isEmpty()) return;
		step = Math.floorMod(step - 1, steps.size());
		finished = false;
	}

	private static Wp nearest(Vec3 feet) {
		Wp best = null;
		double bd = Double.MAX_VALUE;
		for (List<Wp> list : List.of(steps, statics)) {
			for (Wp w : list) {
				double d = dist(feet, w.pos());
				if (d < bd) { bd = d; best = w; }
			}
		}
		return best;
	}

	public static int nearestStepIndex(Vec3 feet) {
		int best = 0;
		double bd = Double.MAX_VALUE;
		for (int i = 0; i < steps.size(); i++) {
			double d = dist(feet, steps.get(i).pos());
			if (d < bd) { bd = d; best = i; }
		}
		return best;
	}

	/** Distance from the player's feet to the bottom-centre of a waypoint's feet block. */
	public static double dist(Vec3 feet, BlockPos p) {
		return feet.distanceTo(new Vec3(p.getX() + 0.5, p.getY(), p.getZ() + 0.5));
	}

	private static String labelOf(Wp w) {
		return w.label() == null || w.label().isEmpty() ? "" : " §f" + w.label();
	}

	private static void ping(Minecraft mc, float pitch) {
		if (Settings.get().sound) mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_PLING, pitch));
	}

	private static void msg(Minecraft mc, String s) {
		if (mc.player != null) mc.player.sendSystemMessage(Component.literal("§3[HR] §r" + s));
	}

	/** Commands are hidden/shown depending on state, so tab-completion must be refreshed. */
	public static void refreshCommands() {
		try {
			if (Minecraft.getInstance().getConnection() != null) ClientCommands.refreshCommandCompletions();
		} catch (Exception ignored) {
		}
	}
}
