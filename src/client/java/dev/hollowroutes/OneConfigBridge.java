package dev.hollowroutes;

import dev.hollowroutes.compat.HrOneConfig;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

/**
 * Keeps OneConfig's page and {@link Settings} in sync: every public static field of
 * {@link HrOneConfig} is mirrored to the {@link Settings} field with the same name
 * (numbers are converted between float/double/int). Only call this class when
 * OneConfig is installed; otherwise its classes would fail to load.
 */
final class OneConfigBridge {
	private record Pair(Field oc, Field ours) {}

	private static HrOneConfig instance;
	private static final List<Pair> pairs = new ArrayList<>();

	private OneConfigBridge() {}

	static boolean init() {
		try {
			for (Field oc : HrOneConfig.class.getDeclaredFields()) {
				int m = oc.getModifiers();
				if (!Modifier.isStatic(m) || !Modifier.isPublic(m) || Modifier.isFinal(m)) continue;
				try {
					pairs.add(new Pair(oc, Settings.class.getField(oc.getName())));
				} catch (NoSuchFieldException e) {
					HollowRoutes.LOGGER.warn("OneConfig option {} has no matching setting", oc.getName());
				}
			}
			copyToOneConfig();             // seed OneConfig with our saved values as its defaults
			instance = new HrOneConfig();
			instance.preload();            // loads OneConfig's own saved values, if any
			pull();
			HollowRoutes.LOGGER.info("OneConfig integration enabled ({} options)", pairs.size());
			return true;
		} catch (Throwable t) {
			HollowRoutes.LOGGER.warn("OneConfig found but integration failed; using built-in menu only", t);
			return false;
		}
	}

	/** Settings → OneConfig (after a change from /hr or our screens). */
	static void push() {
		copyToOneConfig();
		try {
			if (instance != null) instance.save();
		} catch (Throwable ignored) {
		}
	}

	/** OneConfig → Settings. Returns true if something was changed in the OneConfig menu. */
	static boolean pull() {
		Settings s = Settings.get();
		boolean changed = false;
		try {
			for (Pair p : pairs) {
				Object converted = convert(p.oc().get(null), p.ours().getType());
				if (converted != null && !same(p.ours().get(s), converted)) {
					p.ours().set(s, converted);
					changed = true;
				}
			}
		} catch (IllegalAccessException e) {
			return false;
		}
		if (changed) Settings.save(); // also pushes back (normalises clamped values)
		return changed;
	}

	private static void copyToOneConfig() {
		Settings s = Settings.get();
		try {
			for (Pair p : pairs) {
				Object v = convert(p.ours().get(s), p.oc().getType());
				if (v != null) p.oc().set(null, v);
			}
		} catch (IllegalAccessException ignored) {
		}
	}

	private static Object convert(Object v, Class<?> to) {
		if (v == null) return to == String.class ? "" : null;
		if (to == String.class) return v.toString();
		if (to == boolean.class) return v instanceof Boolean b ? b : null;
		if (!(v instanceof Number n)) return null;
		if (to == double.class) return n.doubleValue();
		if (to == float.class) return n.floatValue();
		if (to == int.class) return (int) Math.round(n.doubleValue());
		return null;
	}

	private static boolean same(Object a, Object b) {
		if (a instanceof Number x && b instanceof Number y) {
			double dx = x.doubleValue(), dy = y.doubleValue();
			return Math.abs(dx - dy) <= 1e-4 * Math.max(1, Math.abs(dx));
		}
		return a == null ? b == null : a.equals(b);
	}
}
