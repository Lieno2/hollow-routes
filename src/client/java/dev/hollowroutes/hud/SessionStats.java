package dev.hollowroutes.hud;

import dev.hollowroutes.mobs.MobTracker;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Kills, drops and lap times for the HUD. Reset with /hr stats reset. */
public final class SessionStats {
	/** "RARE DROP! Robotron Reflector (+150% ✯ Magic Find)" and friends. */
	private static final Pattern DROP = Pattern.compile("^([A-Z][A-Z ]*?) DROP! (.+?)(?: \\(\\+.*)?$");
	private static final double KILL_CREDIT_RADIUS = 10;

	static long start = System.currentTimeMillis();
	static int kills;
	static final Map<String, Integer> drops = new LinkedHashMap<>();
	static long lapStart = -1, lastLap = -1, bestLap = -1;
	static int laps;

	private SessionStats() {}

	public static void init() {
		MobTracker.addListener(new MobTracker.Listener() {
			@Override
			public void onDeath(MobTracker.Mob mob) {
				Minecraft mc = Minecraft.getInstance();
				if (mc.player != null && mob.lastPos.distanceTo(mc.player.position()) <= KILL_CREDIT_RADIUS) kills++;
			}
		});
		ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
			if (!overlay) onChat(message.getString());
		});
	}

	static void onChat(String raw) {
		String s = ChatFormatting.stripFormatting(raw);
		if (s == null) return;
		Matcher m = DROP.matcher(s.trim());
		if (m.matches()) drops.merge(m.group(2).trim(), 1, Integer::sum);
	}

	public static void routeStarted() {
		lapStart = System.currentTimeMillis();
	}

	public static void lapDone() {
		long now = System.currentTimeMillis();
		if (lapStart > 0) {
			lastLap = now - lapStart;
			if (bestLap < 0 || lastLap < bestLap) bestLap = lastLap;
			laps++;
		}
		lapStart = now;
	}

	public static void reset() {
		start = System.currentTimeMillis();
		kills = 0;
		drops.clear();
		lapStart = System.currentTimeMillis();
		lastLap = bestLap = -1;
		laps = 0;
	}

	public static double killsPerHour() {
		double hours = Math.max(1.0 / 60, (System.currentTimeMillis() - start) / 3_600_000.0);
		return kills / hours;
	}

	public static List<Map.Entry<String, Integer>> topDrops(int n) {
		List<Map.Entry<String, Integer>> l = new ArrayList<>(drops.entrySet());
		l.sort((a, b) -> b.getValue() - a.getValue());
		return l.subList(0, Math.min(n, l.size()));
	}

	static String time(long ms) {
		if (ms < 0) return "—";
		long s = ms / 1000;
		return s >= 3600 ? String.format("%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String.format("%d:%02d", s / 60, s % 60);
	}
}
