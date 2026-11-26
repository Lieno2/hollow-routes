package dev.hollowroutes;

import dev.hollowroutes.auto.AutoMode;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import java.util.List;

/** Saved routes: load, edit, delete. */
public class RoutesScreen extends Screen {
	private static final int PER_PAGE = 8;
	private final Screen parent;
	private int page;
	private String confirmDelete;
	private String message = "";

	public RoutesScreen(Screen parent) {
		super(Component.literal("Hollow Routes — Routes"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		List<String> names = Route.list();
		int pages = Math.max(1, (names.size() + PER_PAGE - 1) / PER_PAGE);
		page = Math.min(page, pages - 1);
		int w = 310, x = width / 2 - w / 2, y = 40;
		boolean busy = RouteState.isRecording() || AutoMode.isActive();

		for (int i = page * PER_PAGE; i < Math.min(names.size(), (page + 1) * PER_PAGE); i++) {
			String name = names.get(i);
			Route r = safeLoad(name);
			String info = r == null ? "§cunreadable" : (r.absolute ? "§dstatic " : "§bdynamic ") + "§7" + r.stepCount() + " steps"
				+ (r.staticCount() > 0 ? ", " + r.staticCount() + "★" : "") + (r.spawns.isEmpty() ? "" : ", auto") + (r.fingerprint != null ? " §a⚓" : "");
			boolean active = RouteState.hasRoute() && RouteState.active.name.equals(name);

			Button label = Button.builder(Component.literal((active ? "§a▶ " : "") + name + "  " + info), b -> {}).bounds(x, y, 160, 20).build();
			label.active = false;
			addRenderableWidget(label);

			Button load = Button.builder(Component.literal(active ? "Reload" : "Load"), b -> load(name))
				.bounds(x + 164, y, 46, 20)
				.tooltip(Tooltip.create(Component.literal(r != null && r.absolute ? "Show this static route."
					: "Load anchored to the block you're standing in right now."))).build();
			load.active = r != null && !busy && !r.points.isEmpty();
			addRenderableWidget(load);

			Button edit = Button.builder(Component.literal("Edit"), b -> {
				Route rr = safeLoad(name);
				if (rr != null) minecraft.gui.setScreen(new RouteEditorScreen(this, active ? RouteState.active : rr));
			}).bounds(x + 214, y, 46, 20).build();
			edit.active = r != null;
			addRenderableWidget(edit);

			boolean confirming = name.equals(confirmDelete);
			addRenderableWidget(Button.builder(Component.literal(confirming ? "§cSure?" : "Delete"), b -> delete(name))
				.bounds(x + 264, y, 46, 20).build());
			y += 22;
		}

		int by = 40 + PER_PAGE * 22 + 8;
		Button prev = Button.builder(Component.literal("<"), b -> { page--; rebuildWidgets(); }).bounds(x, by, 20, 20).build();
		prev.active = page > 0;
		addRenderableWidget(prev);
		Button next = Button.builder(Component.literal(">"), b -> { page++; rebuildWidgets(); }).bounds(x + 24, by, 20, 20).build();
		next.active = page < pages - 1;
		addRenderableWidget(next);
		addRenderableWidget(Button.builder(Component.literal("Back"), b -> onClose()).bounds(x + w - 100, by, 100, 20).build());
	}

	private static Route safeLoad(String name) {
		try {
			return Route.load(name);
		} catch (Exception e) {
			return null;
		}
	}

	private void load(String name) {
		Route r = safeLoad(name);
		if (r == null || minecraft.player == null) return;
		BlockPos anchor = r.absolute ? BlockPos.ZERO : minecraft.player.blockPosition();
		RouteState.start(r, anchor, 0, minecraft.level);
		message = "§aLoaded " + name + (r.absolute ? " (static)" : " at " + anchor.getX() + " " + anchor.getY() + " " + anchor.getZ());
		rebuildWidgets();
	}

	private void delete(String name) {
		if (!name.equals(confirmDelete)) {
			confirmDelete = name;
			rebuildWidgets();
			return;
		}
		try {
			Route.delete(name);
			if (RouteState.hasRoute() && RouteState.active.name.equals(name)) RouteState.stop();
			message = "§eDeleted " + name;
		} catch (Exception e) {
			message = "§cCould not delete: " + e.getMessage();
		}
		confirmDelete = null;
		rebuildWidgets();
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
		super.extractRenderState(g, mouseX, mouseY, delta);
		g.centeredText(font, title, width / 2, 14, 0xFFFFFFFF);
		List<String> names = Route.list();
		g.centeredText(font, names.isEmpty() ? "§7No routes yet — /hr record <name> or /hr auto start <name>"
			: "§7" + names.size() + " routes" + (message.isEmpty() ? "" : "  " + message), width / 2, 26, 0xFFFFFFFF);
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
