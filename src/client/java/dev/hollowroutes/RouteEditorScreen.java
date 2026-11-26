package dev.hollowroutes;

import dev.hollowroutes.auto.AutoMode;
import dev.hollowroutes.auto.Tsp;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Route editor: top-down map + point list + edit buttons.
 * When the edited route is the one currently loaded ("live"), every change is
 * previewed in the world immediately and the selected point gets a pulsing
 * pillar; the world stays visible behind the editor.
 */
public class RouteEditorScreen extends Screen {
	private static final int PANEL = 0xC0101018, PANEL_EDGE = 0xFF3A3A50;
	private static final int ROW_H = 11;

	private final Screen parent;
	private Route saved;
	private final Route work;
	private final boolean live;
	private final ArrayDeque<String> undo = new ArrayDeque<>();
	private boolean dirty;
	private int selected = -1;
	private int scroll;
	private float zoom = 1f;

	// layout
	private int mapX, mapY, mapW, mapH, listX, listY, listW, listH, btnX, btnW;
	private EditBox labelBox;
	private boolean settingLabel;
	private String status = "";

	public RouteEditorScreen(Screen parent, Route route) {
		super(Component.literal("Edit route"));
		this.parent = parent;
		this.saved = route.copy();
		this.work = route.copy();
		this.live = RouteState.hasRoute() && RouteState.active.name.equals(route.name);
		normalize();
		if (!work.points.isEmpty()) selected = 0;
	}

	/** Steps first (in order), statics after. */
	private void normalize() {
		List<Route.Point> steps = new ArrayList<>(), statics = new ArrayList<>();
		for (Route.Point p : work.points) (p.fixed ? statics : steps).add(p);
		work.points = new ArrayList<>(steps);
		work.points.addAll(statics);
	}

	// ================================================================== layout & widgets

	@Override
	protected void init() {
		int top = 26, bottom = height - 30;
		btnW = 120;
		btnX = width - btnW - 8;
		int rest = btnX - 8 - 8;
		mapX = 8;
		mapY = top;
		mapW = Math.max(120, (int) (rest * 0.55));
		mapH = bottom - top;
		listX = mapX + mapW + 6;
		listY = top;
		listW = btnX - 6 - listX;
		listH = bottom - top;

		int y = top;
		int half = (btnW - 4) / 2, third = (btnW - 8) / 3;
		addRenderableWidget(btn("▲ Up", btnX, y, half, "Move the selected point one earlier in the route.", () -> moveSelected(-1)));
		addRenderableWidget(btn("▼ Down", btnX + half + 4, y, half, "Move the selected point one later in the route.", () -> moveSelected(1)));
		y += 22;
		addRenderableWidget(btn("Step ⇄ Static", btnX, y, btnW,
			"Turn a step into an always-visible static ★ point, or back. Use it to re-add points auto mode skipped.", this::toggleKind));
		y += 22;
		addRenderableWidget(btn("Delete", btnX, y, btnW, "Remove the selected point.", this::deleteSelected));
		y += 24;

		labelBox = new EditBox(font, btnX, y, btnW, 18, Component.literal("Label"));
		labelBox.setMaxLength(48);
		labelBox.setHint(Component.literal("label"));
		labelBox.setResponder(v -> {
			if (settingLabel || selected < 0) return;
			Route.Point p = work.points.get(selected);
			if (!v.equals(p.label == null ? "" : p.label)) {
				snapshot();
				p.label = v;
				changed();
			}
		});
		addRenderableWidget(labelBox);
		y += 22;

		String[] axes = {"X", "Y", "Z"};
		for (int a = 0; a < 3; a++) {
			final int axis = a;
			int bx = btnX + a * (third + 4);
			addRenderableWidget(btn(axes[a] + "−", bx, y, third / 2 + 1, "Nudge −1 on " + axes[a], () -> nudge(axis, -1)));
			addRenderableWidget(btn(axes[a] + "+", bx + third / 2 + 1, y, third / 2, "Nudge +1 on " + axes[a], () -> nudge(axis, 1)));
		}
		y += 24;

		Button here = btn("Move here", btnX, y, half, "Move the selected point to the block you're standing in.", this::moveHere);
		Button insert = btn("Insert here", btnX + half + 4, y, half, "Add a new step at your position, after the selected one.", this::insertHere);
		here.active = live;
		insert.active = live;
		if (!live) {
			Tooltip t = Tooltip.create(Component.literal("Load this route first (/hr load) to use your position."));
			here.setTooltip(t);
			insert.setTooltip(t);
		}
		addRenderableWidget(here);
		addRenderableWidget(insert);
		y += 22;
		addRenderableWidget(btn("Optimize order", btnX, y, btnW,
			"Re-order the steps for the shortest straight-line loop from the anchor. "
				+ "For terrain-aware ordering of auto routes use /hr auto rebuild.", this::optimize));
		y += 22;
		addRenderableWidget(btn("Undo", btnX, y, btnW, "Undo the last change.", this::undo));

		int by = height - 24;
		addRenderableWidget(btn("Save", btnX, by, half, "Save changes to the route file.", this::save));
		addRenderableWidget(btn("Close", btnX + half + 4, by, half, "Close (unsaved changes are discarded).", this::onClose));

		syncLabel();
		updateHighlight();
	}

	private Button btn(String text, int x, int y, int w, String tip, Runnable action) {
		return Button.builder(Component.literal(text), b -> action.run()).bounds(x, y, w, 20)
			.tooltip(Tooltip.create(Component.literal(tip))).build();
	}

	// ================================================================== edits

	private void snapshot() {
		undo.push(work.toJson());
		if (undo.size() > 100) undo.removeLast();
	}

	private void changed() {
		dirty = true;
		if (live) RouteState.replaceActive(work.copy());
		updateHighlight();
	}

	private void undo() {
		if (undo.isEmpty()) { status = "Nothing to undo."; return; }
		Route prev = Route.fromJson(undo.pop());
		work.points = prev.points;
		selected = Math.min(selected, work.points.size() - 1);
		changed();
		syncLabel();
	}

	private void moveSelected(int dir) {
		if (selected < 0) return;
		int j = selected + dir;
		if (j < 0 || j >= work.points.size()) return;
		Route.Point a = work.points.get(selected), b = work.points.get(j);
		if (a.fixed != b.fixed) return; // steps and statics stay in their own group
		snapshot();
		work.points.set(selected, b);
		work.points.set(j, a);
		selected = j;
		ensureVisible();
		changed();
	}

	private void toggleKind() {
		if (selected < 0) return;
		snapshot();
		Route.Point p = work.points.get(selected);
		p.fixed = !p.fixed;
		if (!p.fixed && p.label != null && p.label.startsWith(AutoMode.SKIPPED)) {
			// "skipped ×3: detour +50 blocks" → "×3"
			String l = p.label.substring(AutoMode.SKIPPED.length()).trim();
			int colon = l.indexOf(':');
			p.label = colon >= 0 ? l.substring(0, colon).trim() : l;
		}
		normalize();
		selected = work.points.indexOf(p);
		ensureVisible();
		changed();
		syncLabel();
	}

	private void deleteSelected() {
		if (selected < 0) return;
		snapshot();
		work.points.remove(selected);
		selected = Math.min(selected, work.points.size() - 1);
		changed();
		syncLabel();
	}

	private void nudge(int axis, int d) {
		if (selected < 0) return;
		snapshot();
		Route.Point p = work.points.get(selected);
		if (axis == 0) p.x += d;
		else if (axis == 1) p.y += d;
		else p.z += d;
		changed();
	}

	private int[] myOffset() {
		BlockPos feet = minecraft.player.blockPosition();
		return Route.toOffset(RouteState.anchor, feet, RouteState.rotation);
	}

	private void moveHere() {
		if (!live || selected < 0 || minecraft.player == null) return;
		snapshot();
		int[] o = myOffset();
		Route.Point p = work.points.get(selected);
		p.x = o[0];
		p.y = o[1];
		p.z = o[2];
		changed();
	}

	private void insertHere() {
		if (!live || minecraft.player == null) return;
		snapshot();
		int[] o = myOffset();
		Route.Point p = new Route.Point(o[0], o[1], o[2], "", false);
		int at = selected >= 0 && !work.points.get(selected).fixed ? selected + 1 : (int) work.stepCount();
		work.points.add(at, p);
		selected = at;
		ensureVisible();
		changed();
		syncLabel();
	}

	private void optimize() {
		List<Route.Point> steps = new ArrayList<>();
		for (Route.Point p : work.points) if (!p.fixed) steps.add(p);
		if (steps.size() < 3) { status = "Need at least 3 steps."; return; }
		snapshot();
		int n = steps.size() + 1;
		double[][] d = new double[n][n];
		int[][] c = new int[n][];
		// node 0 = anchor (offset 0,0,0); for static routes start from the first step instead
		c[0] = work.absolute ? new int[]{steps.get(0).x, steps.get(0).y, steps.get(0).z} : new int[]{0, 0, 0};
		for (int i = 0; i < steps.size(); i++) c[i + 1] = new int[]{steps.get(i).x, steps.get(i).y, steps.get(i).z};
		for (int i = 0; i < n; i++) for (int j = 0; j < n; j++) {
			double dx = c[i][0] - c[j][0], dy = (c[i][1] - c[j][1]) * 1.5, dz = c[i][2] - c[j][2]; // climbing costs a bit more
			d[i][j] = Math.sqrt(dx * dx + dy * dy + dz * dz);
		}
		int[] order = Tsp.solve(d, Settings.get().loop);
		Route.Point sel = selected >= 0 ? work.points.get(selected) : null;
		List<Route.Point> out = new ArrayList<>();
		for (int k = 1; k < order.length; k++) out.add(steps.get(order[k] - 1));
		for (Route.Point p : work.points) if (p.fixed) out.add(p);
		int[] ident = new int[n];
		for (int i = 0; i < n; i++) ident[i] = i;
		double before = Tsp.length(d, ident, Settings.get().loop), after = Tsp.length(d, order, Settings.get().loop);
		work.points = out;
		selected = sel == null ? -1 : work.points.indexOf(sel);
		status = String.format("Optimized: %.0f → %.0f blocks", before, after);
		changed();
	}

	private void save() {
		try {
			work.save();
			saved = work.copy();
			dirty = false;
			status = "Saved.";
			if (live) RouteState.replaceActive(work.copy());
		} catch (IOException e) {
			status = "Save failed: " + e.getMessage();
		}
	}

	@Override
	public void onClose() {
		if (live && dirty) RouteState.replaceActive(saved.copy()); // discard unsaved preview
		WaypointRenderer.highlight = null;
		minecraft.gui.setScreen(parent);
	}

	private void syncLabel() {
		if (labelBox == null) return;
		settingLabel = true;
		labelBox.setValue(selected >= 0 && work.points.get(selected).label != null ? work.points.get(selected).label : "");
		settingLabel = false;
	}

	private void updateHighlight() {
		if (!live || selected < 0 || selected >= work.points.size()) {
			WaypointRenderer.highlight = null;
			return;
		}
		WaypointRenderer.highlight = Route.toWorld(RouteState.anchor, work.points.get(selected), RouteState.rotation);
	}

	private void select(int i) {
		selected = i;
		syncLabel();
		updateHighlight();
	}

	private void ensureVisible() {
		int rows = listH / ROW_H - 1;
		if (selected < scroll) scroll = selected;
		if (selected >= scroll + rows) scroll = selected - rows + 1;
	}

	// ================================================================== input

	@Override
	public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
		double mx = e.x(), my = e.y();
		if (in(mx, my, listX, listY, listW, listH)) {
			int row = (int) ((my - listY - 4) / ROW_H) + scroll;
			if (row >= 0 && row < work.points.size()) select(row);
			return true;
		}
		if (in(mx, my, mapX, mapY, mapW, mapH)) {
			int best = -1;
			double bd = 8 * 8;
			for (int i = 0; i < work.points.size(); i++) {
				int[] s = toScreen(work.points.get(i).x, work.points.get(i).z);
				double d = (s[0] - mx) * (s[0] - mx) + (s[1] - my) * (s[1] - my);
				if (d < bd) { bd = d; best = i; }
			}
			if (best >= 0) {
				select(best);
				ensureVisible();
			}
			return true;
		}
		return super.mouseClicked(e, doubleClick);
	}

	@Override
	public boolean mouseScrolled(double mx, double my, double h, double v) {
		if (in(mx, my, listX, listY, listW, listH)) {
			int rows = listH / ROW_H - 1;
			scroll = Math.max(0, Math.min(Math.max(0, work.points.size() - rows), scroll - (int) Math.signum(v) * 3));
			return true;
		}
		if (in(mx, my, mapX, mapY, mapW, mapH)) {
			zoom = Math.max(1f, Math.min(12f, zoom * (v > 0 ? 1.25f : 0.8f)));
			return true;
		}
		return super.mouseScrolled(mx, my, h, v);
	}

	private static boolean in(double x, double y, int rx, int ry, int rw, int rh) {
		return x >= rx && x < rx + rw && y >= ry && y < ry + rh;
	}

	// ================================================================== drawing

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
		// no blur: keep the world visible so live edits can be seen
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
		panel(g, mapX, mapY, mapW, mapH);
		panel(g, listX, listY, listW, listH);
		panel(g, btnX - 4, 22, btnW + 8, height - 22 - 4);
		g.fill(0, 0, width, 20, PANEL);

		super.extractRenderState(g, mouseX, mouseY, delta);

		String kind = work.absolute ? "§dstatic route" : live ? "§alive in world" : "§7not loaded (offsets only)";
		g.text(font, "§lEdit §b" + work.name + "§r  " + kind + (dirty ? "  §e● unsaved" : ""), 8, 6, 0xFFFFFFFF);
		g.text(font, "§7" + work.stepCount() + " steps, " + work.staticCount() + " static"
			+ (work.spawns.isEmpty() ? "" : ", " + work.spawns.size() + " spawn records"), width / 2 + 20, 6, 0xFFFFFFFF);

		drawMap(g);
		drawList(g);

		String info = status;
		if (selected >= 0 && selected < work.points.size()) {
			Route.Point p = work.points.get(selected);
			info = (p.fixed ? "§d★ static" : "§eStep #" + (stepNumber(selected))) + "§r  offset " + p.x + " " + p.y + " " + p.z;
			if (live && minecraft.player != null) {
				BlockPos w = Route.toWorld(RouteState.anchor, p, RouteState.rotation);
				info += String.format("  §7world %d %d %d  §a%.1fm away", w.getX(), w.getY(), w.getZ(),
					Math.sqrt(minecraft.player.blockPosition().distSqr(w)));
			}
			if (!status.isEmpty()) info += "   §6" + status;
		}
		g.text(font, info, 8, height - 18, 0xFFFFFFFF);
	}

	private void panel(GuiGraphicsExtractor g, int x, int y, int w, int h) {
		g.fill(x, y, x + w, y + h, PANEL);
		g.outline(x, y, w, h, PANEL_EDGE);
	}

	private int stepNumber(int index) {
		int n = 0;
		for (int i = 0; i <= index; i++) if (!work.points.get(i).fixed) n++;
		return n;
	}

	private void drawList(GuiGraphicsExtractor g) {
		g.enableScissor(listX + 1, listY + 1, listX + listW - 1, listY + listH - 1);
		int y = listY + 4;
		int stepNo = 0;
		for (int i = 0; i < work.points.size(); i++) {
			Route.Point p = work.points.get(i);
			if (!p.fixed) stepNo++;
			if (i < scroll) continue;
			if (y > listY + listH - ROW_H) break;
			if (i == selected) g.fill(listX + 2, y - 1, listX + listW - 2, y + ROW_H - 1, 0x80FF40FF);
			boolean skipped = p.label != null && p.label.startsWith(AutoMode.SKIPPED);
			String head = p.fixed ? (skipped ? "§8✕" : "§d★") : "§e#" + stepNo;
			String text = head + " §7" + p.x + " " + p.y + " " + p.z + (p.label == null || p.label.isEmpty() ? "" : (skipped ? " §8" : " §f") + p.label);
			g.text(font, font.plainSubstrByWidth(text, listW - 8), listX + 4, y, 0xFFFFFFFF);
			y += ROW_H;
		}
		if (work.points.isEmpty()) g.text(font, "§7No points yet.", listX + 4, y, 0xFFFFFFFF);
		g.disableScissor();
	}

	// ---- map: top-down X/Z, north up

	private double cx, cz, scale;

	private void computeView() {
		int minX = 0, maxX = 0, minZ = 0, maxZ = 0;
		boolean first = work.absolute;
		for (Route.Point p : work.points) {
			if (first) { minX = maxX = p.x; minZ = maxZ = p.z; first = false; }
			minX = Math.min(minX, p.x); maxX = Math.max(maxX, p.x);
			minZ = Math.min(minZ, p.z); maxZ = Math.max(maxZ, p.z);
		}
		double spanX = Math.max(8, maxX - minX), spanZ = Math.max(8, maxZ - minZ);
		scale = Math.min((mapW - 20) / spanX, (mapH - 20) / spanZ) * zoom;
		if (zoom > 1.01f && selected >= 0) {
			cx = work.points.get(selected).x;
			cz = work.points.get(selected).z;
		} else {
			cx = (minX + maxX) / 2.0;
			cz = (minZ + maxZ) / 2.0;
		}
	}

	private int[] toScreen(double x, double z) {
		computeView();
		return new int[]{(int) Math.round(mapX + mapW / 2.0 + (x - cx) * scale), (int) Math.round(mapY + mapH / 2.0 + (z - cz) * scale)};
	}

	private void drawMap(GuiGraphicsExtractor g) {
		g.enableScissor(mapX + 1, mapY + 1, mapX + mapW - 1, mapY + mapH - 1);
		computeView();

		// path lines between steps
		List<int[]> steps = new ArrayList<>();
		if (!work.absolute) steps.add(toScreen(0, 0));
		for (Route.Point p : work.points) if (!p.fixed) steps.add(toScreen(p.x, p.z));
		for (int i = 0; i + 1 < steps.size(); i++) line(g, steps.get(i), steps.get(i + 1), 0xFF5080A0);
		if (Settings.get().loop && steps.size() > 2) line(g, steps.getLast(), steps.getFirst(), 0x60507080);

		// anchor
		if (!work.absolute) {
			int[] a = toScreen(0, 0);
			dot(g, a, 3, 0xFF40FF60);
		}
		// points
		int total = (int) work.stepCount(), stepNo = 0;
		for (int i = 0; i < work.points.size(); i++) {
			Route.Point p = work.points.get(i);
			int[] s = toScreen(p.x, p.z);
			int color;
			if (p.fixed) {
				color = p.label != null && p.label.startsWith(AutoMode.SKIPPED) ? 0xFF707070 : 0xFFC060FF;
			} else {
				float t = total <= 1 ? 0 : (float) stepNo++ / (total - 1);
				color = lerp(0xFF00E5FF, 0xFFFFD000, t);
			}
			if (i == selected) dot(g, s, 4, 0xFFFFFFFF);
			dot(g, s, 2, color);
		}
		// player
		if (live && minecraft.player != null) {
			int[] o = myOffset();
			dot(g, toScreen(o[0], o[2]), 2, 0xFFFF3030);
		}
		g.disableScissor();
		g.text(font, "§8N↑  scroll = zoom" + (zoom > 1.01f ? String.format(" ×%.1f", zoom) : ""), mapX + 4, mapY + mapH - 11, 0xFFFFFFFF);
	}

	private static void dot(GuiGraphicsExtractor g, int[] s, int r, int color) {
		g.fill(s[0] - r, s[1] - r, s[0] + r + 1, s[1] + r + 1, color);
	}

	private static void line(GuiGraphicsExtractor g, int[] a, int[] b, int color) {
		int steps = Math.max(Math.abs(b[0] - a[0]), Math.abs(b[1] - a[1]));
		for (int i = 0; i <= steps; i += 1) {
			double t = steps == 0 ? 0 : (double) i / steps;
			int x = (int) Math.round(a[0] + (b[0] - a[0]) * t), y = (int) Math.round(a[1] + (b[1] - a[1]) * t);
			g.fill(x, y, x + 1, y + 1, color);
		}
	}

	private static int lerp(int c1, int c2, float t) {
		int r = (int) (((c1 >> 16) & 0xFF) * (1 - t) + ((c2 >> 16) & 0xFF) * t);
		int gr = (int) (((c1 >> 8) & 0xFF) * (1 - t) + ((c2 >> 8) & 0xFF) * t);
		int b = (int) ((c1 & 0xFF) * (1 - t) + (c2 & 0xFF) * t);
		return 0xFF000000 | r << 16 | gr << 8 | b;
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
