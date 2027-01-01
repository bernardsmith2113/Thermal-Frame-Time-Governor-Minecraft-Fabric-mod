package dev.thermalgovernor.workload;

import dev.thermalgovernor.config.GovernorConfig;

/**
 * Pure target calculation for one workload level.
 *
 * <p>Levels: 0 = player's own settings, 1 = mild, 2 = moderate, 3 = strong,
 * 4 = emergency stabilisation. Only categories enabled in the config are touched.</p>
 */
public record WorkloadTargets(int viewDistance, int maxFps, String particles, double entityDistanceScaling) {

	/** The player's own value, used when a category is disabled or at level 0. */
	public static WorkloadTargets baseline(int baseViewDistance, int baseMaxFps, String baseParticles, double baseEntityScaling) {
		return new WorkloadTargets(baseViewDistance, baseMaxFps, baseParticles, baseEntityScaling);
	}

	public static WorkloadTargets compute(int baseViewDistance, int baseMaxFps, String baseParticles,
			double baseEntityScaling, int level, GovernorConfig config) {
		if (level <= 0) {
			return baseline(baseViewDistance, baseMaxFps, baseParticles, baseEntityScaling);
		}
		int clampedLevel = Math.min(4, level);

		String particles = baseParticles;
		if (config.controlParticles) {
			String wanted = clampedLevel >= 2 ? "minimal" : "decreased";
			particles = worseOf(baseParticles, wanted);
		}

		double entity = baseEntityScaling;
		if (config.controlEntityDistance) {
			double wanted = clampedLevel >= 2 ? 0.5 : 0.75;
			entity = Math.min(baseEntityScaling, wanted);
		}

		int view = baseViewDistance;
		if (config.controlRenderDistance) {
			int reduction = switch (clampedLevel) {
				case 1 -> 1;
				case 2 -> 2;
				case 3 -> 4;
				default -> Math.max(4, config.maxRenderDistanceReduction);
			};
			reduction = Math.min(reduction, Math.max(0, config.maxRenderDistanceReduction));
			int floor = Math.max(2, Math.min(config.minRenderDistance, baseViewDistance));
			view = Math.max(floor, baseViewDistance - reduction);
		}

		int fps = baseMaxFps;
		if (config.controlFpsCap && clampedLevel >= 3) {
			boolean unlimited = baseMaxFps <= 0 || baseMaxFps >= 260;
			double factor = clampedLevel >= 4 ? 0.6 : 0.75;
			int cap = (int) Math.round(config.targetFps * factor);
			cap = Math.max(config.minFpsCap, cap);
			cap = Math.max(20, Math.min(260, cap));
			fps = unlimited ? cap : Math.min(baseMaxFps, cap);
		}

		return new WorkloadTargets(view, fps, particles, entity);
	}

	/** Returns the heavier particle setting of the two. */
	private static String worseOf(String current, String candidate) {
		return particleRank(candidate) > particleRank(current) ? candidate : current;
	}

	private static int particleRank(String value) {
		if (value == null) {
			return 0;
		}
		return switch (value) {
			case "minimal" -> 2;
			case "decreased" -> 1;
			default -> 0;
		};
	}
}
