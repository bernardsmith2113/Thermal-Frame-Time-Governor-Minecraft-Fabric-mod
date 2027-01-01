package dev.thermalgovernor.governor;

import java.util.Locale;

import dev.thermalgovernor.config.GovernorConfig;
import dev.thermalgovernor.telemetry.ThermalSnapshot;
import dev.thermalgovernor.telemetry.ThermalStatus;
import dev.thermalgovernor.telemetry.ThermalTrend;
import dev.thermalgovernor.telemetry.frame.FrameTimeStats;

/**
 * The adaptive decision engine.
 *
 * <p>It combines two independent signals:</p>
 * <ul>
 *   <li>thermal pressure: Android thermal status, current headroom, 10 second forecast and trend;</li>
 *   <li>frame pressure: average interval, 1% low, spikes and stability against the effective
 *       frame-time target.</li>
 * </ul>
 *
 * <p>Both are mapped to 0..1, then the larger one wins and a small bonus is added when both are
 * elevated. That lets the engine react to an approaching thermal problem while FPS is still fine,
 * and to bad frame pacing while the device is thermally healthy.</p>
 *
 * <p>Stability rules: a condition must persist for {@code minConditionMillis}, a state must be held
 * for {@code minStateMillis}, level increases respect {@code cooldownMillis}, and improvements go
 * through RECOVERY with one step down per {@code recoveryStepMillis}. Workload level is also
 * evaluated while the state stays the same, so HIGH_PRESSURE can escalate from level 3 to 4 when
 * pressure becomes much worse.</p>
 */
public final class GovernorEngine {
	private static final int MIN_FRAME_SAMPLES = 10;
	private GovernorState state = GovernorState.NORMAL;
	private int level;
	private long stateSinceMillis;
	private long levelChangedAtMillis = Long.MIN_VALUE / 4;
	private long recoveryStepAtMillis;
	private GovernorState candidate = GovernorState.NORMAL;
	private long candidateSinceMillis;
	private int levelCandidate;
	private long levelCandidateSinceMillis;
	private GovernorDecision last = GovernorDecision.IDLE;

	public GovernorDecision evaluate(ThermalSnapshot thermal, FrameTimeStats stats, GovernorConfig config,
			long nowMillis) {
		return evaluate(thermal, stats, config, nowMillis, config.targetFrameMillis());
	}

	public GovernorDecision evaluate(ThermalSnapshot thermal, FrameTimeStats stats, GovernorConfig config,
			long nowMillis, double effectiveTargetMillis) {
		if (!config.governorEnabled) {
			forceNormal(nowMillis, "automatic governance is off");
			return last;
		}

		boolean thermalAvailable = thermal != null && thermal.available();
		double thermalPressure = thermalAvailable ? thermalPressure(thermal, config) : 0.0;
		double targetMillis = effectiveTargetMillis > 0.0 && !Double.isNaN(effectiveTargetMillis)
				? effectiveTargetMillis : config.targetFrameMillis();
		boolean frameReady = stats != null && stats.hasSamples() && stats.sampleCount() >= MIN_FRAME_SAMPLES;
		// Do not use unreliable frame pressure during warm-up. Valid thermal pressure can still
		// drive the governor on its own while frame samples are accumulating.
		double framePressure = frameReady ? framePressure(stats, config, targetMillis) : 0.0;

		if (!frameReady && !(thermalAvailable && thermalPressure > 0.0)) {
			// Not enough evidence yet: keep the current state, only refresh the reason.
			last = new GovernorDecision(state, effectiveLevel(config), level, "waiting for frame samples",
					thermalPressure, 0.0);
			return last;
		}

		double combined = combine(thermalPressure, framePressure);
		double thresholdOffset = (1 - config.aggressiveness) * 0.04 - (config.aggressiveness == 2 ? 0.04 : 0.0);
		double enterWatch = 0.22 + thresholdOffset;
		double enterReduce = 0.45 + thresholdOffset;
		double enterHigh = 0.72 + thresholdOffset;

		GovernorState target = GovernorState.NORMAL;
		if (combined >= enterHigh) {
			target = GovernorState.HIGH_PRESSURE;
		} else if (combined >= enterReduce) {
			target = GovernorState.REDUCE;
		} else if (combined >= enterWatch) {
			target = GovernorState.WATCH;
		}

		if (state == GovernorState.RECOVERY) {
			if (target.severity() == 0) {
				if (level == 0) {
					state = GovernorState.NORMAL;
					stateSinceMillis = nowMillis;
					last = new GovernorDecision(state, effectiveLevel(config), 0,
							"conditions healthy", thermalPressure, framePressure);
					return last;
				}
				stepRecovery(config, nowMillis, thermalPressure, framePressure);
				return last;
			}
			// Pressure returned during recovery. Leave recovery and let the normal escalation
			// rules (condition persistence, dwell and cooldown) decide. The current reduction
			// level is kept until then, so workload is never increased abruptly here.
			state = GovernorState.NORMAL;
			stateSinceMillis = nowMillis;
			candidate = GovernorState.NORMAL;
			candidateSinceMillis = nowMillis;
			levelCandidate = 0;
		}

		boolean escalation = target.severity() > state.severity();
		boolean improvement = target.severity() < state.severity();

		if (escalation) {
			if (candidate != target) {
				candidate = target;
				candidateSinceMillis = nowMillis;
			}
			boolean persisted = nowMillis - candidateSinceMillis >= config.minConditionMillis;
			boolean dwellOk = nowMillis - stateSinceMillis >= config.minStateMillis;
			boolean cooldownOk = nowMillis - levelChangedAtMillis >= config.cooldownMillis;
			if (persisted && dwellOk && cooldownOk) {
				state = target;
				stateSinceMillis = nowMillis;
				int newLevel = Math.max(level, levelFor(target, combined, thermal, config));
				if (newLevel != level) {
					level = newLevel;
					levelChangedAtMillis = nowMillis;
				}
				levelCandidate = 0;
				last = new GovernorDecision(state, effectiveLevel(config), level,
						describe(target, thermal, stats, config, thermalPressure, framePressure, targetMillis),
						thermalPressure, framePressure);
				return last;
			}
			last = new GovernorDecision(state, effectiveLevel(config), level,
					"elevated " + (thermalAvailable && thermalPressure >= framePressure ? "thermal" : "frame")
							+ " pressure, confirming",
					thermalPressure, framePressure);
			return last;
		}

		if (improvement) {
			candidate = GovernorState.NORMAL;
			candidateSinceMillis = nowMillis;
			levelCandidate = 0;
			if (level == 0) {
				state = GovernorState.NORMAL;
				stateSinceMillis = nowMillis;
				last = new GovernorDecision(state, effectiveLevel(config), 0,
						"conditions healthy", thermalPressure, framePressure);
				return last;
			}
			// Gradual recovery: only step down after the configured recovery interval.
			if (state != GovernorState.RECOVERY) {
				state = GovernorState.RECOVERY;
				stateSinceMillis = nowMillis;
				recoveryStepAtMillis = nowMillis;
			}
			stepRecovery(config, nowMillis, thermalPressure, framePressure);
			return last;
		}

		// Same state: evaluate the desired workload level independently so pressure can
		// escalate the level while the state stays the same.
		int desiredLevel = levelFor(state, combined, thermal, config);
		if (desiredLevel > level) {
			if (levelCandidate != desiredLevel) {
				levelCandidate = desiredLevel;
				levelCandidateSinceMillis = nowMillis;
			}
			boolean persisted = nowMillis - levelCandidateSinceMillis >= config.minConditionMillis;
			boolean dwellOk = nowMillis - stateSinceMillis >= config.minStateMillis;
			boolean cooldownOk = nowMillis - levelChangedAtMillis >= config.cooldownMillis;
			if (persisted && dwellOk && cooldownOk) {
				level = desiredLevel;
				levelChangedAtMillis = nowMillis;
				levelCandidate = 0;
				last = new GovernorDecision(state, effectiveLevel(config), level,
						"escalated workload level to " + level + " under continued "
								+ (thermalAvailable && thermalPressure >= framePressure ? "thermal" : "frame")
								+ " pressure",
						thermalPressure, framePressure);
				return last;
			}
			last = new GovernorDecision(state, effectiveLevel(config), level,
					"pressure increasing, confirming workload level " + desiredLevel,
					thermalPressure, framePressure);
			return last;
		}
		levelCandidate = 0;

		last = new GovernorDecision(state, effectiveLevel(config), level,
				describe(state, thermal, stats, config, thermalPressure, framePressure, targetMillis),
				thermalPressure, framePressure);
		return last;
	}

	private void stepRecovery(GovernorConfig config, long nowMillis, double thermalPressure, double framePressure) {
		if (nowMillis - recoveryStepAtMillis >= config.recoveryStepMillis) {
			recoveryStepAtMillis = nowMillis;
			if (level > 0) {
				level--;
				levelChangedAtMillis = nowMillis;
			}
			if (level == 0) {
				state = GovernorState.NORMAL;
				stateSinceMillis = nowMillis;
			}
		}
		last = new GovernorDecision(state, effectiveLevel(config), level,
				level > 0 ? "restoring workload, " + level + " level(s) left" : "conditions healthy",
				thermalPressure, framePressure);
	}

	private int effectiveLevel(GovernorConfig config) {
		return config.monitoringOnly ? 0 : level;
	}

	private void forceNormal(long nowMillis, String reason) {
		state = GovernorState.NORMAL;
		level = 0;
		stateSinceMillis = nowMillis;
		levelChangedAtMillis = nowMillis;
		candidate = GovernorState.NORMAL;
		candidateSinceMillis = nowMillis;
		levelCandidate = 0;
		last = new GovernorDecision(state, 0, 0, reason, 0.0, 0.0);
	}

	private static int levelFor(GovernorState target, double combined, ThermalSnapshot thermal, GovernorConfig config) {
		return switch (target) {
			case WATCH -> 1;
			case REDUCE -> 2;
			case HIGH_PRESSURE -> {
				boolean emergency = combined >= 0.9
						|| (thermal != null && thermal.available() && thermal.status() != null
						&& thermal.status().severity() >= ThermalStatus.SEVERE.severity());
				yield emergency ? 4 : 3;
			}
			default -> 0;
		};
	}

	private static double combine(double thermalPressure, double framePressure) {
		double combined = Math.max(thermalPressure, framePressure);
		if (thermalPressure > 0.3 && framePressure > 0.3) {
			combined += 0.1;
		}
		return Math.min(1.0, combined);
	}

	/** Thermal pressure from status, current headroom, forecast headroom and trend. */
	public static double thermalPressure(ThermalSnapshot thermal, GovernorConfig config) {
		if (thermal == null || !thermal.available()) {
			return 0.0;
		}
		double pressure = 0.0;
		ThermalStatus status = thermal.status();
		if (status != null) {
			pressure = Math.max(pressure, status.severity());
		}
		if (thermal.hasHeadroom()) {
			pressure = Math.max(pressure, headroomPressure(thermal.currentHeadroom(), config.watchHeadroom));
		}
		if (thermal.hasForecast()) {
			pressure = Math.max(pressure,
					headroomPressure(thermal.forecastHeadroom(), config.forecastWatchHeadroom) + 0.05);
		}
		if (thermal.trend() == ThermalTrend.WORSENING) {
			pressure += 0.05;
		}
		return Math.max(0.0, Math.min(1.0, pressure));
	}

	/**
	 * Maps headroom to 0..1. Android reports 1.0 at the severe throttling threshold, so values at
	 * or above the configured watch level are the interesting range.
	 */
	public static double headroomPressure(double headroom, double watchThreshold) {
		double floor = watchThreshold * 0.6;
		if (headroom <= floor) {
			return 0.0;
		}
		double value = (headroom - floor) / (1.0 - floor);
		return Math.max(0.0, Math.min(1.0, value));
	}

	/** Frame-time pressure from average interval, 1% low, spikes and stability. */
	public static double framePressure(FrameTimeStats stats, GovernorConfig config) {
		return framePressure(stats, config, config.targetFrameMillis());
	}

	/** Frame-time pressure using an effective target that accounts for cap and VSync. */
	public static double framePressure(FrameTimeStats stats, GovernorConfig config, double targetMillis) {
		if (stats == null || !stats.hasSamples() || targetMillis <= 0.0 || Double.isNaN(targetMillis)) {
			return 0.0;
		}
		double averageRatio = stats.averageMillis() / targetMillis;
		double lowRatio = stats.onePercentLowMillis() / targetMillis;

		double pressure = frameRamp(averageRatio, config.frameTimeWatchFactor,
				config.frameTimeReduceFactor, config.frameTimeHighFactor);
		pressure = Math.max(pressure,
				frameRamp(lowRatio, config.frameTimeWatchFactor * 1.05,
						config.frameTimeReduceFactor * 1.05, config.frameTimeHighFactor * 1.1) * 0.9);
		if (stats.spikes() > config.spikeCountThreshold) {
			pressure += 0.15;
		}
		if (stats.stabilityPercent() < config.minStabilityPercent) {
			pressure += 0.10;
		}
		return Math.max(0.0, Math.min(1.0, pressure));
	}

	/**
	 * Piecewise frame-time ramp that gives {@code watch}, {@code reduce} and {@code high} distinct
	 * meanings: 0 at watch, 0.45 at reduce and 1.0 at high.
	 */
	static double frameRamp(double value, double watch, double reduce, double high) {
		if (value <= watch) {
			return 0.0;
		}
		double reducePoint = Math.max(watch, reduce);
		if (value <= reducePoint) {
			if (reducePoint <= watch) {
				return 0.0;
			}
			return ramp(value, watch, reducePoint) * 0.45;
		}
		double highPoint = Math.max(reducePoint, high);
		if (highPoint <= reducePoint) {
			return 1.0;
		}
		return 0.45 + ramp(value, reducePoint, highPoint) * 0.55;
	}

	private static double ramp(double value, double low, double high) {
		if (high <= low) {
			return value >= high ? 1.0 : 0.0;
		}
		double normalised = (value - low) / (high - low);
		return Math.max(0.0, Math.min(1.0, normalised));
	}

	private String describe(GovernorState target, ThermalSnapshot thermal, FrameTimeStats stats,
			GovernorConfig config, double thermalPressure, double framePressure, double targetMillis) {
		StringBuilder builder = new StringBuilder();
		builder.append(target.displayName()).append(": ");
		if (thermalPressure >= framePressure && thermal != null && thermal.available()) {
			builder.append("thermal pressure ");
			builder.append(String.format(Locale.ROOT, "%.2f", thermalPressure));
			if (thermal.hasHeadroom()) {
				builder.append(String.format(Locale.ROOT, ", headroom %.2f", thermal.currentHeadroom()));
			}
			if (thermal.hasForecast()) {
				builder.append(String.format(Locale.ROOT, ", 10s forecast %.2f", thermal.forecastHeadroom()));
			}
			if (thermal.trend() != ThermalTrend.UNKNOWN) {
				builder.append(", trend ").append(thermal.trend().name().toLowerCase(Locale.ROOT));
			}
		} else {
			builder.append(String.format(Locale.ROOT, "frame pressure %.2f", framePressure));
			builder.append(String.format(Locale.ROOT, ", avg %.1f ms vs target %.1f ms",
					stats.averageMillis(), targetMillis));
			if (stats.onePercentLowMillis() > 0.0) {
				builder.append(String.format(Locale.ROOT, ", 1%% low %.1f ms", stats.onePercentLowMillis()));
			}
			if (stats.spikes() > 0) {
				builder.append(", spikes ").append(stats.spikes());
			}
		}
		return builder.toString();
	}

	public GovernorState state() {
		return state;
	}

	public int level() {
		return level;
	}

	public GovernorDecision lastDecision() {
		return last;
	}

	public void reset(long nowMillis) {
		state = GovernorState.NORMAL;
		level = 0;
		stateSinceMillis = nowMillis;
		levelChangedAtMillis = Long.MIN_VALUE / 4;
		recoveryStepAtMillis = nowMillis;
		candidate = GovernorState.NORMAL;
		candidateSinceMillis = nowMillis;
		levelCandidate = 0;
		levelCandidateSinceMillis = nowMillis;
		last = GovernorDecision.IDLE;
	}
}
