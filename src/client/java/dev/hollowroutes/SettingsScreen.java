package dev.hollowroutes;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.function.BiConsumer;

/** Simple vanilla-style settings screen: /hr menu */
public class SettingsScreen extends Screen {
	static final int W = 150, H = 20, GAP = 4, ROW = H + GAP;
	private final Screen parent;

	public SettingsScreen(Screen parent) {
		super(Component.literal("Hollow Routes"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		Settings s = Settings.get();
		int left = width / 2 - W - GAP / 2;
		int right = width / 2 + GAP / 2;
		int y = 38;

		// ---- left column: route behaviour
		addRenderableWidget(CycleButton.<Integer>builder(
				m -> Component.literal(m == Settings.MODE_ALL ? "Show all" : "Step by step"), s.mode)
			.withValues(Settings.MODE_STEPS, Settings.MODE_ALL)
			.withTooltip(m -> Tooltip.create(Component.literal(m == Settings.MODE_ALL
				? "Every waypoint is visible at once, nothing advances."
				: "Only the current step and a few ahead are shown; the route advances as you reach each one.")))
			.create(left, y, W, H, Component.literal("Mode"), (b, v) -> change(x -> x.mode = v)));

		addRenderableWidget(new IntSlider(left, y + ROW, "Steps ahead", 0, 20, s.visibleAhead,
			v -> change(x -> x.visibleAhead = v),
			"How many upcoming steps to draw after the current one."));

		addRenderableWidget(new DoubleSlider(left, y + ROW * 2, "Reach radius", 0.5, 10, s.reachRadius,
			v -> change(x -> x.reachRadius = v),
			"How close you need to get (blocks) for the next step to activate."));

		toggle(left, y + ROW * 3, "Progressive fade", s.progressive, (x, v) -> x.progressive = v,
			"Steps further ahead are drawn fainter and smaller, so the screen stays clean.");
		toggle(left, y + ROW * 4, "Loop route", s.loop, (x, v) -> x.loop = v,
			"After the last step, go back to step 1.");
		toggle(left, y + ROW * 5, "Sound", s.sound, (x, v) -> x.sound = v,
			"Ping when you reach a step.");

		// ---- right column: what to show
		toggle(right, y, "Anchor as step #1", s.anchorAsStep, (x, v) -> x.anchorAsStep = v,
			"Include the anchor block itself as the first step of the route.");
		toggle(right, y + ROW, "Anchor marker", s.showAnchor, (x, v) -> x.showAnchor = v,
			"Show a faint green box on the anchor block.");
		toggle(right, y + ROW * 2, "Static waypoints", s.showStatic, (x, v) -> x.showStatic = v,
			"Show the route's static (★) points, added with /hr addstatic.");
		toggle(right, y + ROW * 3, "Labels", s.showLabels, (x, v) -> x.showLabels = v,
			"Floating #number / label text above waypoints.");
		toggle(right, y + ROW * 4, "Path lines", s.showLines, (x, v) -> x.showLines = v,
			"Lines connecting consecutive steps.");
		toggle(right, y + ROW * 5, "Tracer", s.showTracer, (x, v) -> x.showTracer = v,
			"Line from you to the current step.");

		// ---- bottom
		addRenderableWidget(Button.builder(Component.literal("Routes & editor…"), b -> minecraft.gui.setScreen(new RoutesScreen(this)))
			.tooltip(Tooltip.create(Component.literal("Load, edit (map view, reorder, nudge, re-add skipped points) or delete routes.")))
			.bounds(left, y + ROW * 6 + GAP, W, H).build());
		addRenderableWidget(Button.builder(Component.literal("Auto mode…"), b -> minecraft.gui.setScreen(new AutoSettingsScreen(this)))
			.tooltip(Tooltip.create(Component.literal("Spawn detection, automatic route building and skip rules (/hr auto).")))
			.bounds(right, y + ROW * 6 + GAP, W, H).build());

		int by = y + ROW * 7 + GAP;
		addRenderableWidget(Button.builder(Component.literal("Smart routing…"), b -> minecraft.gui.setScreen(FeatureScreens.smart(this)))
			.tooltip(Tooltip.create(Component.literal("Advance on kill, respawn timers & smart order, skip occupied spots, walking path.")))
			.bounds(left, by, W, H).build());
		addRenderableWidget(Button.builder(Component.literal("Anchor finder…"), b -> minecraft.gui.setScreen(FeatureScreens.anchor(this)))
			.tooltip(Tooltip.create(Component.literal("Find a route's anchor automatically in new lobbies (block fingerprint).")))
			.bounds(right, by, W, H).build());
		addRenderableWidget(Button.builder(Component.literal("HUD & keys…"), b -> minecraft.gui.setScreen(FeatureScreens.hud(this)))
			.tooltip(Tooltip.create(Component.literal("Stats panel (kills/hour, laps, drops) and keybinds.")))
			.bounds(left, by + ROW, W, H).build());
		addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose())
			.bounds(right, by + ROW, W, H).build());
	}

	private void toggle(int x, int y, String name, boolean value, BiConsumer<Settings, Boolean> setter, String tip) {
		addRenderableWidget(CycleButton.onOffBuilder(value)
			.withTooltip(v -> Tooltip.create(Component.literal(tip)))
			.create(x, y, W, H, Component.literal(name), (b, v) -> change(st -> setter.accept(st, v))));
	}

	private static void change(java.util.function.Consumer<Settings> c) {
		c.accept(Settings.get());
		Settings.save();
		HollowRoutes.onSettingsChanged();
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
		super.extractRenderState(g, mouseX, mouseY, delta);
		g.centeredText(font, title, width / 2, 14, 0xFFFFFFFF);

		String status;
		if (RouteState.isRecording()) {
			status = "§cRecording §f" + RouteState.recording.name + " §7(" + RouteState.recording.points.size() + " points)";
		} else if (RouteState.hasRoute()) {
			status = "§aActive: §f" + RouteState.active.name + " §7— step " + (RouteState.step + 1) + "/" + RouteState.steps.size()
				+ (RouteState.statics.isEmpty() ? "" : ", " + RouteState.statics.size() + " static");
		} else {
			status = "§7No route loaded — " + Route.list().size() + " saved. Use /hr load <name>.";
		}
		g.centeredText(font, status, width / 2, 28, 0xFFFFFFFF);


	}

	@Override
	public void onClose() {
		minecraft.gui.setScreen(parent);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	// ---------------------------------------------------------------- sliders

	static final class IntSlider extends AbstractSliderButton {
		private final String name;
		private final int min, max;
		private final java.util.function.IntConsumer apply;

		IntSlider(int x, int y, String name, int min, int max, int value, java.util.function.IntConsumer apply, String tip) {
			super(x, y, W, H, Component.empty(), (double) (value - min) / (max - min));
			this.name = name;
			this.min = min;
			this.max = max;
			this.apply = apply;
			setTooltip(Tooltip.create(Component.literal(tip)));
			updateMessage();
		}

		private int current() {
			return (int) Math.round(min + value * (max - min));
		}

		@Override
		protected void updateMessage() {
			setMessage(Component.literal(name + ": " + current()));
		}

		@Override
		protected void applyValue() {
			apply.accept(current());
		}
	}

	static final class DoubleSlider extends AbstractSliderButton {
		private final String name;
		private final double min, max;
		private final java.util.function.DoubleConsumer apply;

		DoubleSlider(int x, int y, String name, double min, double max, double value, java.util.function.DoubleConsumer apply, String tip) {
			super(x, y, W, H, Component.empty(), (value - min) / (max - min));
			this.name = name;
			this.min = min;
			this.max = max;
			this.apply = apply;
			setTooltip(Tooltip.create(Component.literal(tip)));
			updateMessage();
		}

		private double current() {
			return Math.round((min + value * (max - min)) * 2) / 2.0; // 0.5 steps
		}

		@Override
		protected void updateMessage() {
			setMessage(Component.literal(name + ": " + current()));
		}

		@Override
		protected void applyValue() {
			apply.accept(current());
		}
	}
}
