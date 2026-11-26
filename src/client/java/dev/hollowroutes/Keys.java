package dev.hollowroutes;

import com.mojang.blaze3d.platform.InputConstants;
import dev.hollowroutes.anchor.AnchorService;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** Keybinds (unbound by default; set them in Options → Controls → Hollow Routes). */
public final class Keys {
	private static KeyMapping next, prev, pause, menu, editor, find;

	private Keys() {}

	public static void init() {
		KeyMapping.Category cat = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("hollowroutes", "main"));
		next = reg("next", cat);
		prev = reg("prev", cat);
		pause = reg("pause", cat);
		menu = reg("menu", cat);
		editor = reg("editor", cat);
		find = reg("find_anchor", cat);
	}

	private static KeyMapping reg(String name, KeyMapping.Category cat) {
		return KeyMappingHelper.registerKeyMapping(
			new KeyMapping("key.hollowroutes." + name, InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.getValue(), cat));
	}

	public static void tick(Minecraft mc) {
		if (mc.player == null) return;
		while (next.consumeClick()) {
			if (RouteState.hasRoute()) RouteState.advance(mc, RouteState.Reason.MANUAL);
		}
		while (prev.consumeClick()) {
			if (RouteState.hasRoute()) RouteState.back();
		}
		while (pause.consumeClick()) {
			if (!RouteState.hasRoute()) continue;
			RouteState.paused = !RouteState.paused;
			mc.player.sendOverlayMessage(Component.literal(RouteState.paused ? "§6Route paused" : "§aRoute resumed"));
		}
		while (menu.consumeClick()) mc.gui.setScreen(new SettingsScreen(null));
		while (editor.consumeClick()) {
			if (RouteState.hasRoute()) mc.gui.setScreen(new RouteEditorScreen(null, RouteState.active));
			else mc.gui.setScreen(new RoutesScreen(null));
		}
		while (find.consumeClick()) {
			Route r = RouteState.hasRoute() ? RouteState.active : null;
			if (r == null) {
				try {
					String name = Settings.get().anchorAutoRoute.isBlank() ? Settings.get().lastRoute : Settings.get().anchorAutoRoute;
					r = name.isBlank() ? null : Route.load(name);
				} catch (Exception ignored) {
				}
			}
			if (r == null) {
				mc.player.sendOverlayMessage(Component.literal("§eNo route to find — load one once first."));
				continue;
			}
			String err = AnchorService.findNow(mc, r);
			mc.player.sendOverlayMessage(Component.literal(err != null ? "§e" + err : "§7Searching for the anchor of §b" + r.name + "§7…"));
		}
	}
}
