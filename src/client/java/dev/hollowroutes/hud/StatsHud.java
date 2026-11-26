package dev.hollowroutes.hud;

import dev.hollowroutes.RouteState;
import dev.hollowroutes.Settings;
import dev.hollowroutes.anchor.AnchorService;
import dev.hollowroutes.auto.AutoMode;
import dev.hollowroutes.smart.SmartRouting;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Small stats panel: route progress, lap times, kills/hour, drops. */
public final class StatsHud {
	private StatsHud() {}

	public static void init() {
		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("hollowroutes", "stats"), StatsHud::draw);
	}

	private static void draw(GuiGraphicsExtractor g, DeltaTracker delta) {
		Settings cfg = Settings.get();
		Minecraft mc = Minecraft.getInstance();
		if (!cfg.hudEnabled || mc.player == null) return;
		boolean busy = RouteState.hasRoute() || AutoMode.isActive() || AnchorService.searching();
		if (cfg.hudOnlyWithRoute && !busy) return;

		List<String> lines = new ArrayList<>();
		lines.add("§b§lHollow Routes");
		if (RouteState.hasRoute()) {
			String route = "§f" + RouteState.active.name;
			if (RouteState.paused) route += " §6(paused)";
			lines.add(route);
			if (!RouteState.steps.isEmpty()) {
				lines.add("§7Step §e" + (RouteState.step + 1) + "§7/" + RouteState.steps.size()
					+ (RouteState.laps > 0 ? " §7lap §e" + (RouteState.laps + 1) : "") + (cfg.smartOrder ? " §d smart" : ""));
			}
			long cur = SessionStats.lapStart > 0 ? System.currentTimeMillis() - SessionStats.lapStart : -1;
			lines.add("§7Lap §f" + SessionStats.time(cur) + " §7last §f" + SessionStats.time(SessionStats.lastLap)
				+ " §7best §a" + SessionStats.time(SessionStats.bestLap));
		}
		lines.add(String.format("§7Kills §f%d §7(§e%.0f§7/h)  §7session §f%s", SessionStats.kills, SessionStats.killsPerHour(),
			SessionStats.time(System.currentTimeMillis() - SessionStats.start)));
		double learned = SmartRouting.learnedSeconds();
		if (learned > 0) lines.add(String.format("§7Respawn ≈ §f%.0fs §8(learned)", learned));
		if (AutoMode.isCollecting()) lines.add("§6Auto: §f" + AutoMode.route().spawns.size() + " §7spawn points");
		if (AnchorService.searching()) lines.add(String.format("§7Finding anchor… §f%.0f%%", AnchorService.progress() * 100));
		if (cfg.hudShowDrops && !SessionStats.drops.isEmpty()) {
			lines.add("§7Drops:");
			for (Map.Entry<String, Integer> e : SessionStats.topDrops(5)) lines.add(" §f" + e.getKey() + " §7×" + e.getValue());
		}

		Font font = mc.font;
		int w = 0;
		for (String l : lines) w = Math.max(w, font.width(l));
		int h = lines.size() * (font.lineHeight + 1) + 4;
		w += 8;
		int sw = mc.getWindow().getGuiScaledWidth(), sh = mc.getWindow().getGuiScaledHeight();
		int x = (int) ((sw - w) * cfg.hudX / 100.0), y = (int) ((sh - h) * cfg.hudY / 100.0);
		g.fill(x, y, x + w, y + h, 0x90000000);
		int ty = y + 3;
		for (String l : lines) {
			g.text(font, l, x + 4, ty, 0xFFFFFFFF);
			ty += font.lineHeight + 1;
		}
	}
}
