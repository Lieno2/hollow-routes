package dev.hollowroutes;

import dev.hollowroutes.auto.AutoMode;
import dev.hollowroutes.auto.PathPreview;
import dev.hollowroutes.smart.SmartRouting;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.gizmos.TextGizmo;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * Draws waypoints with vanilla's gizmo system. Gizmos emitted during the
 * client tick are kept by Minecraft and drawn on every frame until the next
 * tick, so emitting once per tick is enough.
 */
public final class WaypointRenderer {
	private static final int CURRENT = 0xFF00E5FF;  // cyan
	private static final int NEXT = 0xFFFFD000;     // yellow
	private static final int LATER = 0xFFFFFFFF;    // white
	private static final int STATIC = 0xFFC060FF;   // purple
	private static final int RECORD = 0xFFFF4060;   // red-pink
	private static final int ANCHOR = 0xFF40FF60;   // green
	private static final int SPAWN = 0xFFFF9020;    // orange (auto mode spawn points)
	private static final int PATH = 0xE080FFB0;     // walking path

	/** World position (feet block) to highlight, set by the route editor. */
	public static BlockPos highlight;
	private static long frame;

	private WaypointRenderer() {}

	public static void tick(Minecraft mc) {
		if (mc.player == null || mc.level == null) return;
		if (RouteState.hasRoute() && !RouteState.paused) {
			if (Settings.get().mode == Settings.MODE_ALL) drawAll();
			else drawSteps(mc);
			drawStatics();
			drawAnchor();
		}
		if (RouteState.isRecording()) drawRecording();
		if (AutoMode.isActive()) drawAuto();
		if (highlight != null) drawHighlight();
	}

	/** Pulsing magenta pillar on the point selected in the editor. */
	private static void drawHighlight() {
		frame++;
		float pulse = 0.55f + 0.45f * (float) Math.sin(frame * 0.35);
		int color = fade(0xFFFF40FF, pulse);
		AABB box = new AABB(highlight.below()).inflate(0.06);
		Gizmos.cuboid(box, GizmoStyle.strokeAndFill(color, 4f, fade(0xFFFF40FF, 0.25f * pulse))).setAlwaysOnTop();
		Vec3 base = new Vec3(highlight.getX() + 0.5, highlight.getY(), highlight.getZ() + 0.5);
		Gizmos.line(base, base.add(0, 40, 0), color, 3f).setAlwaysOnTop();
		Gizmos.billboardText("EDITING", top(highlight, 2.2),
			TextGizmo.Style.forColorAndCentered(0xFFFF80FF).withScale(0.6f)).setAlwaysOnTop();
	}

	// ---------------------------------------------------------------- auto mode

	private static void drawAuto() {
		BlockPos anchor = AutoMode.anchor();
		if (!AutoMode.route().absolute) {
			box(anchor, ANCHOR, true);
			Gizmos.billboardText(AutoMode.isCollecting() ? "AUTO ANCHOR" : "BUILDING…", top(anchor, 1.6),
				TextGizmo.Style.forColorAndCentered(ANCHOR).withScale(0.5f)).setAlwaysOnTop();
		}
		var positions = AutoMode.spawnPositions();
		var spawns = AutoMode.route().spawns;
		for (int i = 0; i < positions.size() && i < spawns.size(); i++) {
			int hits = spawns.get(i).hits;
			boolean included = hits >= Settings.get().autoMinHits;
			int color = included ? SPAWN : fade(SPAWN, 0.35f);
			box(positions.get(i), color, false);
			Gizmos.billboardText("×" + hits, top(positions.get(i), 1.3),
				TextGizmo.Style.forColorAndCentered(color).withScale(0.4f)).setAlwaysOnTop();
		}
	}

	// ---------------------------------------------------------------- step by step

	private static void drawSteps(Minecraft mc) {
		Settings cfg = Settings.get();
		List<RouteState.Wp> pts = RouteState.steps;
		int n = pts.size();
		if (n == 0) return;
		int ahead = Math.min(cfg.visibleAhead, n - 1);

		// visiting order to draw: the fixed sequence, or the smart prediction
		List<Integer> seq = new ArrayList<>();
		seq.add(RouteState.step);
		if (cfg.smartOrder) {
			seq.addAll(SmartRouting.predict(RouteState.step, ahead));
		} else {
			for (int i = 1; i <= ahead; i++) {
				int idx = RouteState.step + i;
				if (idx >= n) {
					if (!cfg.loop) break;
					idx %= n;
				}
				seq.add(idx);
			}
		}

		// draw back to front so the current step ends up on top
		for (int i = seq.size() - 1; i >= 0; i--) {
			int idx = seq.get(i);
			RouteState.Wp w = pts.get(idx);

			// progressive: each step further ahead is fainter and smaller
			float strength = cfg.progressive ? 1f - (float) i / (ahead + 1) : 1f;
			int base = i == 0 ? CURRENT : i == 1 ? NEXT : LATER;
			int color = fade(base, i == 0 ? 1f : Math.max(0.25f, strength));

			box(w.pos(), color, i == 0);
			if (cfg.showLabels) {
				float scale = i == 0 ? 0.6f : cfg.progressive ? Math.max(0.25f, 0.45f * strength) : 0.4f;
				label(w, color, scale, i == 0 ? 1.6 : 1.3, timer(idx));
			}
			if (cfg.showLines && i + 1 < seq.size()) {
				Gizmos.line(center(w.pos()), center(pts.get(seq.get(i + 1)).pos()), fade(color, 0.8f), i == 0 ? 3f : 2f).setAlwaysOnTop();
			}
		}

		// respawn countdowns on the other waypoints nearby
		if (cfg.showTimers) {
			Vec3 me = mc.player.position();
			for (int idx = 0; idx < n; idx++) {
				if (seq.contains(idx)) continue;
				BlockPos p = pts.get(idx).pos();
				if (p.distToCenterSqr(me) > 64 * 64) continue;
				String t = timer(idx);
				if (t.isEmpty()) continue;
				box(p, 0x50FFFFFF, false);
				Gizmos.billboardText(t, top(p, 1.2), TextGizmo.Style.forColorAndCentered(0xFFFFFFFF).withScale(0.35f)).setAlwaysOnTop();
			}
		}

		// how to get to the current step: real walking path if known, else a straight tracer
		RouteState.Wp cur = RouteState.current();
		List<BlockPos> path = PathPreview.path();
		if (cfg.showWalkPath && !path.isEmpty()) {
			Vec3 prev = mc.player.position().add(0, 0.1, 0);
			for (BlockPos p : path) {
				Vec3 v = new Vec3(p.getX() + 0.5, p.getY() + 0.1, p.getZ() + 0.5);
				if (v.distanceToSqr(prev) < 0.01) continue;
				Gizmos.line(prev, v, PATH, 2.5f).setAlwaysOnTop();
				prev = v;
			}
			if (cur != null) Gizmos.line(prev, center(cur.pos()), PATH, 2.5f).setAlwaysOnTop();
		} else if (cfg.showTracer && cur != null) {
			Vec3 from = mc.player.position().add(0, 0.05, 0);
			Gizmos.line(from, center(cur.pos()), fade(CURRENT, 0.6f), 2f).setAlwaysOnTop();
		}
		if (RouteState.waitingForKill && cur != null) {
			Gizmos.billboardText("KILL IT", top(cur.pos(), 2.1), TextGizmo.Style.forColorAndCentered(0xFFFF5050).withScale(0.5f)).setAlwaysOnTop();
		}
	}

	/** "12s" while the point's mob is respawning, "" otherwise. */
	private static String timer(int idx) {
		if (!Settings.get().showTimers) return "";
		double s = SmartRouting.readyIn(idx);
		return s > 0.5 ? String.format("§c⏱ %.0fs", s) : "";
	}

	// ---------------------------------------------------------------- show all (static mode)

	private static void drawAll() {
		Settings cfg = Settings.get();
		List<RouteState.Wp> pts = RouteState.steps;
		for (int i = 0; i < pts.size(); i++) {
			RouteState.Wp w = pts.get(i);
			box(w.pos(), NEXT, false);
			if (cfg.showLabels) label(w, NEXT, 0.4f, 1.3);
			if (cfg.showLines) {
				int j = i + 1;
				if (j >= pts.size()) {
					if (!cfg.loop || pts.size() < 3) continue;
					j = 0;
				}
				Gizmos.line(center(w.pos()), center(pts.get(j).pos()), fade(NEXT, 0.6f), 2f).setAlwaysOnTop();
			}
		}
	}

	private static void drawStatics() {
		Settings cfg = Settings.get();
		if (!cfg.showStatic) return;
		for (RouteState.Wp w : RouteState.statics) {
			boolean skipped = w.label() != null && w.label().startsWith(AutoMode.SKIPPED);
			int color = skipped ? 0x60A0A0A0 : STATIC;
			box(w.pos(), color, false);
			if (cfg.showLabels) {
				String text = "★" + (w.label() == null || w.label().isEmpty() ? " static " + w.number() : " " + w.label());
				Gizmos.billboardText(text, top(w.pos(), 1.3),
					TextGizmo.Style.forColorAndCentered(color).withScale(skipped ? 0.3f : 0.45f)).setAlwaysOnTop();
			}
		}
	}

	private static void drawAnchor() {
		Settings cfg = Settings.get();
		// if the anchor is a step it is already drawn as one
		if (!cfg.showAnchor || cfg.anchorAsStep || RouteState.active.absolute) return;
		box(RouteState.anchor, fade(ANCHOR, 0.5f), false);
		if (cfg.showLabels) {
			Gizmos.billboardText("anchor", top(RouteState.anchor, 1.2),
				TextGizmo.Style.forColorAndCentered(fade(ANCHOR, 0.7f)).withScale(0.3f)).setAlwaysOnTop();
		}
	}

	// ---------------------------------------------------------------- recording

	private static void drawRecording() {
		Route r = RouteState.recording;
		BlockPos anchor = RouteState.recordAnchor;
		if (!r.absolute) {
			box(anchor, ANCHOR, true);
			Gizmos.billboardText("ANCHOR (" + r.name + ")", top(anchor, 1.6),
				TextGizmo.Style.forColorAndCentered(ANCHOR).withScale(0.5f)).setAlwaysOnTop();
		}
		BlockPos prev = r.absolute ? null : anchor;
		int stepNo = 0, staticNo = 0;
		for (Route.Point p : r.points) {
			BlockPos pos = Route.toWorld(anchor, p, 0);
			if (p.fixed) {
				box(pos, STATIC, false);
				Gizmos.billboardText("★" + (++staticNo), top(pos, 1.3),
					TextGizmo.Style.forColorAndCentered(STATIC).withScale(0.4f)).setAlwaysOnTop();
				continue;
			}
			box(pos, RECORD, false);
			Gizmos.billboardText("#" + (++stepNo), top(pos, 1.3),
				TextGizmo.Style.forColorAndCentered(RECORD).withScale(0.4f)).setAlwaysOnTop();
			if (prev != null) Gizmos.line(center(prev), center(pos), fade(RECORD, 0.8f), 2f).setAlwaysOnTop();
			prev = pos;
		}
	}

	// ---------------------------------------------------------------- helpers

	private static void label(RouteState.Wp w, int color, float scale, double height) {
		label(w, color, scale, height, "");
	}

	private static void label(RouteState.Wp w, int color, float scale, double height, String suffix) {
		String text = "#" + w.number() + (w.label() == null || w.label().isEmpty() ? "" : " " + w.label()) + (suffix.isEmpty() ? "" : " " + suffix);
		Gizmos.billboardText(text, top(w.pos(), height),
			TextGizmo.Style.forColorAndCentered(color).withScale(scale)).setAlwaysOnTop();
	}

	/** Highlights the block you stand ON (one below the stored feet position). */
	private static void box(BlockPos feet, int color, boolean strong) {
		AABB aabb = new AABB(feet.below()).inflate(0.002);
		int alpha = (color >>> 24) & 0xFF;
		int fill = (color & 0x00FFFFFF) | ((int) (alpha * (strong ? 0.33f : 0.16f)) << 24);
		Gizmos.cuboid(aabb, GizmoStyle.strokeAndFill(color, strong ? 3f : 1.5f, fill)).setAlwaysOnTop();
	}

	private static Vec3 center(BlockPos feet) {
		return new Vec3(feet.getX() + 0.5, feet.getY() + 0.1, feet.getZ() + 0.5);
	}

	private static Vec3 top(BlockPos feet, double h) {
		return new Vec3(feet.getX() + 0.5, feet.getY() + h, feet.getZ() + 0.5);
	}

	private static int fade(int argb, float alpha) {
		int a = Math.round(((argb >>> 24) & 0xFF) * Math.max(0.1f, Math.min(1f, alpha)));
		return (argb & 0x00FFFFFF) | (a << 24);
	}
}
