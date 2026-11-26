package dev.hollowroutes;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;

/** A settings page built from a list of options: sections of toggles/sliders in 3 columns. */
public class OptionsScreen extends Screen {
	public sealed interface Opt permits Header, Toggle, Num, Text, Action {}

	public record Header(String text) implements Opt {}

	public record Toggle(String name, String tip, Supplier<Boolean> get, Consumer<Boolean> set) implements Opt {}

	/** display = value shown = stored × scale (e.g. 100 for percentages). */
	public record Num(String name, String tip, double min, double max, double step, DoubleSupplier get, DoubleConsumer set,
					  String unit) implements Opt {}

	public record Text(String name, String tip, Supplier<String> get, Consumer<String> set) implements Opt {}

	public record Action(String name, String tip, Runnable run) implements Opt {}

	private static final int COLS = 3, W = 140, H = 20, GAP = 4, HEADER = 13;

	private final Screen parent;
	private final List<Opt> opts;
	private final Supplier<String> status;
	private final List<int[]> headers = new ArrayList<>(); // y positions
	private final List<String> headerText = new ArrayList<>();

	public OptionsScreen(Screen parent, String title, Supplier<String> status, List<Opt> opts) {
		super(Component.literal(title));
		this.parent = parent;
		this.opts = opts;
		this.status = status;
	}

	@Override
	protected void init() {
		headers.clear();
		headerText.clear();
		int total = COLS * W + (COLS - 1) * GAP;
		int left = width / 2 - total / 2;
		int y = 38, col = 0;
		for (Opt o : opts) {
			if (o instanceof Header h) {
				if (col != 0) { y += H + GAP; col = 0; }
				headers.add(new int[]{left, y + 2});
				headerText.add(h.text());
				y += HEADER;
				continue;
			}
			if (o instanceof Text t) {
				if (col != 0) { y += H + GAP; col = 0; }
				EditBox box = new EditBox(font, left, y, total, H, Component.literal(t.name()));
				box.setMaxLength(64);
				box.setValue(t.get().get());
				box.setHint(Component.literal(t.name()));
				box.setTooltip(Tooltip.create(Component.literal(t.tip())));
				box.setResponder(v -> { t.set().accept(v); changed(); });
				addRenderableWidget(box);
				y += H + GAP;
				continue;
			}
			int x = left + col * (W + GAP);
			if (o instanceof Toggle t) {
				addRenderableWidget(CycleButton.onOffBuilder(t.get().get())
					.withTooltip(v -> Tooltip.create(Component.literal(t.tip())))
					.create(x, y, W, H, Component.literal(t.name()), (b, v) -> { t.set().accept(v); changed(); }));
			} else if (o instanceof Num n) {
				addRenderableWidget(new Slider(x, y, n));
			} else if (o instanceof Action a) {
				addRenderableWidget(Button.builder(Component.literal(a.name()), b -> a.run().run())
					.tooltip(Tooltip.create(Component.literal(a.tip()))).bounds(x, y, W, H).build());
			}
			if (++col == COLS) { col = 0; y += H + GAP; }
		}
		addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose())
			.bounds(width / 2 - 75, Math.max(y + (col == 0 ? 6 : H + GAP + 6), height - 26), 150, H).build());
	}

	private static void changed() {
		Settings.save();
		HollowRoutes.onSettingsChanged();
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
		super.extractRenderState(g, mouseX, mouseY, delta);
		g.centeredText(font, title, width / 2, 12, 0xFFFFFFFF);
		if (status != null) g.centeredText(font, status.get(), width / 2, 24, 0xFFFFFFFF);
		for (int i = 0; i < headers.size(); i++) {
			g.text(font, "§7" + headerText.get(i), headers.get(i)[0], headers.get(i)[1], 0xFFFFFFFF);
		}
	}

	@Override
	public void onClose() {
		minecraft.gui.setScreen(parent);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	private static final class Slider extends AbstractSliderButton {
		private final Num n;

		Slider(int x, int y, Num n) {
			super(x, y, W, H, Component.empty(), (clamp(n.get().getAsDouble(), n) - n.min()) / (n.max() - n.min()));
			this.n = n;
			setTooltip(Tooltip.create(Component.literal(n.tip())));
			updateMessage();
		}

		private static double clamp(double v, Num n) {
			return Math.max(n.min(), Math.min(n.max(), v));
		}

		private double current() {
			double v = n.min() + value * (n.max() - n.min());
			return Math.round(v / n.step()) * n.step();
		}

		@Override
		protected void updateMessage() {
			double v = current();
			String s = n.step() >= 1 ? String.valueOf((long) Math.round(v)) : String.format("%.1f", v);
			setMessage(Component.literal(n.name() + ": " + (v <= 0 && n.min() <= 0 && n.unit().contains("off") ? "off" : s + n.unit().replace("|off", ""))));
		}

		@Override
		protected void applyValue() {
			n.set().accept(current());
			changed();
		}
	}
}
