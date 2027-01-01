package dev.thermalgovernor.governor;

import java.util.Locale;

/**
 * Effective frame-time target for the governor.
 *
 * <p>The measured client-loop interval includes waits for the player's frame-rate limit and for
 * VSync. The target therefore accounts for the player's own configured FPS cap (captured before
 * the governor changed it) and for a reliable display refresh rate when VSync is on. The
 * governor's own reduced cap is deliberately not passed in, so lowering the cap cannot feed
 * back into the target and make the governor mask its own slowdown.</p>
 *
 * <p>When the display refresh rate is unknown, VSync is noted but no refresh value is guessed;
 * the target stays at the governor target or the player's cap, whichever is lower.</p>
 */
public record EffectiveFpsTarget(
		int governorTargetFps,
		int configuredCapFps,
		boolean vsyncEnabled,
		int displayRefreshRate,
		int effectiveFps,
		double frameMillis,
		String source
) {
	/** Minecraft's maxFps option value that means "unlimited". */
	public static final int UNLIMITED_CAP = 260;

	public static EffectiveFpsTarget compute(int governorTargetFps, int configuredCapFps,
			boolean vsyncEnabled, int displayRefreshRate) {
		int target = Math.max(1, governorTargetFps);
		int effective = target;
		StringBuilder source = new StringBuilder("governor target ").append(target).append(" FPS");

		boolean capLimited = configuredCapFps > 0 && configuredCapFps < UNLIMITED_CAP;
		if (capLimited) {
			if (configuredCapFps < effective) {
				effective = configuredCapFps;
				source.setLength(0);
				source.append("player cap ").append(configuredCapFps).append(" FPS");
			} else {
				source.append(" (player cap ").append(configuredCapFps).append(" FPS)");
			}
		}

		if (vsyncEnabled) {
			if (displayRefreshRate > 0) {
				if (displayRefreshRate < effective) {
					effective = displayRefreshRate;
					source.setLength(0);
					source.append("VSync ").append(displayRefreshRate).append(" Hz");
				} else {
					source.append(", VSync ").append(displayRefreshRate).append(" Hz");
				}
			} else {
				source.append(", VSync on (refresh rate unknown)");
			}
		}

		double frameMillis = 1000.0 / effective;
		return new EffectiveFpsTarget(target, configuredCapFps, vsyncEnabled, displayRefreshRate,
				effective, frameMillis, source.toString());
	}

	public String summary() {
		return String.format(Locale.ROOT, "%d FPS (%.1f ms): %s", effectiveFps, frameMillis, source);
	}
}
