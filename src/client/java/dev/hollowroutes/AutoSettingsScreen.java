package dev.hollowroutes;

import dev.hollowroutes.auto.AutoMode;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import static dev.hollowroutes.SettingsScreen.GAP;
import static dev.hollowroutes.SettingsScreen.H;
import static dev.hollowroutes.SettingsScreen.ROW;
import static dev.hollowroutes.SettingsScreen.W;

/** Auto mode settings page, opened from /hr menu. */
public class AutoSettingsScreen extends Screen {
	private final Screen parent;

	public AutoSettingsScreen(Screen parent) {
		super(Component.literal("Hollow Routes — Auto mode"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		Settings s = Settings.get();
		int left = width / 2 - W - GAP / 2;
		int right = width / 2 + GAP / 2;
		int y = 56;

		EditBox mob = new EditBox(font, left, y, W * 2 + GAP, H, Component.literal("Mob name"));
		mob.setMaxLength(64);
		mob.setValue(s.autoMob);
		mob.setHint(Component.literal("Mob name, e.g. Automaton"));
		mob.setTooltip(Tooltip.create(Component.literal("Part of the mob's name tag to watch for (not case sensitive).")));
		mob.setResponder(v -> change(x -> x.autoMob = v));
		addRenderableWidget(mob);

		addRenderableWidget(new SettingsScreen.DoubleSlider(left, y + ROW, "Detect distance", 4, 96, s.autoDetectDistance,
			v -> change(x -> x.autoDetectDistance = v),
			"Mobs that first appear further away than this are ignored (they probably walked into view instead of spawning). "
				+ "Lower it if you get false spawn points."));
		addRenderableWidget(new SettingsScreen.DoubleSlider(right, y + ROW, "Merge radius", 0, 8, s.autoMergeRadius,
			v -> change(x -> x.autoMergeRadius = v),
			"Spawns this close to a known point count as the same spawn point."));
		addRenderableWidget(new SettingsScreen.IntSlider(left, y + ROW * 2, "Min hits", 1, 20, s.autoMinHits,
			v -> change(x -> x.autoMinHits = v),
			"A spawn point needs at least this many spawns to be put in the route. Raise it to skip rare spots."));
		addRenderableWidget(CycleButton.onOffBuilder(s.autoTerrain)
			.withTooltip(v -> Tooltip.create(Component.literal(
				"On: order points by real walking distance (pathfinding over loaded blocks: walls, jumps, drops). "
					+ "Off: straight-line distance. Unreachable pairs fall back to straight lines.")))
			.create(right, y + ROW * 2, W, H, Component.literal("Terrain aware"), (b, v) -> change(x -> x.autoTerrain = v)));

		// ---- skip rules
		int sy = y + ROW * 3 + 14;
		addRenderableWidget(new SettingsScreen.DoubleSlider(left, sy, "Max detour", 0, 150, s.autoMaxDetour,
			v -> change(x -> x.autoMaxDetour = v),
			"Skip a spawn point if visiting it adds more than this many blocks to the lap (for an average point). 0 = never skip for distance."));
		addRenderableWidget(new SettingsScreen.DoubleSlider(right, sy, "Hit weight", 0, 3, s.autoHitWeight,
			v -> change(x -> x.autoHitWeight = v),
			"How much spawn frequency matters. 0 = all points equal. 1 = a point with twice the spawns may cost twice the detour."));
		addRenderableWidget(new SettingsScreen.DoubleSlider(left, sy + ROW, "Max twist", 0, 10, s.autoMaxTwist,
			v -> change(x -> x.autoMaxTwist = v),
			"Skip awkward spots whose walking path is more than this many times the straight line (behind walls, long stairs). 0 = off."));
		addRenderableWidget(new SettingsScreen.DoubleSlider(right, sy + ROW, "Max skipped %", 0, 90, s.autoMaxSkipShare * 100,
			v -> change(x -> x.autoMaxSkipShare = v / 100.0),
			"Never skip more than this share of the spawn points."));
		addRenderableWidget(CycleButton.onOffBuilder(s.autoSkipUnreachable)
			.withTooltip(v -> Tooltip.create(Component.literal("Skip points no walking path could reach (needs Terrain aware).")))
			.create(left, sy + ROW * 2, W, H, Component.literal("Skip unreachable"), (b, v) -> change(x -> x.autoSkipUnreachable = v)));
		addRenderableWidget(CycleButton.onOffBuilder(s.autoKeepSkipped)
			.withTooltip(v -> Tooltip.create(Component.literal("Keep skipped points as faded markers so you can see them and re-add them in the editor.")))
			.create(right, sy + ROW * 2, W, H, Component.literal("Show skipped"), (b, v) -> change(x -> x.autoKeepSkipped = v)));

		int by = sy + ROW * 3 + 6;
		Button stop = Button.builder(Component.literal("Stop & build"), b -> {
			String err = AutoMode.stop(minecraft);
			if (err == null) onClose();
			else b.setTooltip(Tooltip.create(Component.literal(err)));
		}).bounds(left, by, W, H).build();
		stop.active = AutoMode.isCollecting();
		addRenderableWidget(stop);

		addRenderableWidget(Button.builder(Component.literal("Back"), b -> onClose()).bounds(right, by, W, H).build());
	}

	private static void change(java.util.function.Consumer<Settings> c) {
		c.accept(Settings.get());
		Settings.save();
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
		super.extractRenderState(g, mouseX, mouseY, delta);
		g.centeredText(font, title, width / 2, 14, 0xFFFFFFFF);
		g.centeredText(font, "§7" + AutoMode.status().replace("§r", "§7"), width / 2, 28, 0xFFFFFFFF);
		g.centeredText(font, "§8Start with /hr auto start <name> while standing on your anchor block", width / 2, 40, 0xFFFFFFFF);
		g.text(font, "§7Skip rules §8(applied when the route is built; /hr auto rebuild to re-apply)", width / 2 - SettingsScreen.W - SettingsScreen.GAP / 2, 56 + SettingsScreen.ROW * 3 + 3, 0xFFFFFFFF);
	}

	@Override
	public void onClose() {
		minecraft.gui.setScreen(parent);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
