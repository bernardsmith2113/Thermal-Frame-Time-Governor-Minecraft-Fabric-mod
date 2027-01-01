package dev.thermalgovernor.governor;

import org.junit.jupiter.api.Test;

import dev.thermalgovernor.config.GovernorConfig;
import dev.thermalgovernor.telemetry.ThermalSnapshot;
import dev.thermalgovernor.telemetry.ThermalStatus;
import dev.thermalgovernor.telemetry.ThermalTrend;
import dev.thermalgovernor.telemetry.frame.FrameTimeStats;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GovernorEngineTest {

	private static GovernorConfig config() {
		GovernorConfig config = new GovernorConfig();
		config.validate();
		return config;
	}

	private static FrameTimeStats stats(double averageMillis, double onePercentLowMillis, int spikes, double stability) {
		return stats(120, averageMillis, onePercentLowMillis, spikes, stability);
	}

	private static FrameTimeStats stats(int samples, double averageMillis, double onePercentLowMillis, int spikes,
			double stability) {
		return new FrameTimeStats(samples, averageMillis, averageMillis * 2, onePercentLowMillis, 2.0, stability, spikes,
				1000.0 / averageMillis, averageMillis, 0L);
	}

	private static ThermalSnapshot thermal(double headroom, double forecast, ThermalStatus status, ThermalTrend trend) {
		return new ThermalSnapshot(true, "test", null, status, headroom, forecast, trend, System.currentTimeMillis(), 1L);
	}

	private static ThermalSnapshot noThermal() {
		return ThermalSnapshot.unavailable("test", "not available");
	}

	@Test
	void healthyConditionsKeepLevelZero() {
		GovernorEngine engine = new GovernorEngine();
		GovernorConfig config = config();
		engine.evaluate(noThermal(), stats(11.0, 12.0, 0, 95.0), config, 1000L);
		GovernorDecision decision = engine.evaluate(noThermal(), stats(11.0, 12.0, 0, 95.0), config, 20000L);
		assertEquals(GovernorState.NORMAL, decision.state());
		assertEquals(0, decision.controlLevel());
	}

	@Test
	void framePressureAloneEscalatesWithoutThermalData() {
		GovernorEngine engine = new GovernorEngine();
		GovernorConfig config = config();
		FrameTimeStats bad = stats(24.0, 40.0, 30, 40.0);
		engine.evaluate(noThermal(), bad, config, 1000L);
		engine.evaluate(noThermal(), bad, config, 2000L);
		GovernorDecision decision = engine.evaluate(noThermal(), bad, config, 5000L);
		assertEquals(GovernorState.HIGH_PRESSURE, decision.state());
		assertTrue(decision.controlLevel() >= 3);
		assertTrue(decision.reason().toLowerCase().contains("frame pressure"));
		assertEquals(0.0, decision.thermalPressure(), 0.0001);
	}

	@Test
	void risingHeadroomPressureEscalatesWhileFpsIsFine() {
		GovernorEngine engine = new GovernorEngine();
		GovernorConfig config = config();
		FrameTimeStats healthy = stats(11.0, 12.0, 0, 95.0);
		ThermalSnapshot hot = thermal(0.92, 0.99, ThermalStatus.MODERATE, ThermalTrend.WORSENING);
		engine.evaluate(hot, healthy, config, 1000L);
		engine.evaluate(hot, healthy, config, 2000L);
		GovernorDecision decision = engine.evaluate(hot, healthy, config, 5000L);
		assertTrue(decision.thermalPressure() > 0.6);
		assertTrue(decision.state().severity() >= GovernorState.REDUCE.severity());
	}

	@Test
	void thermalAndFramePressureCombine() {
		GovernorConfig config = config();
		double thermalOnly = GovernorEngine.thermalPressure(thermal(0.85, 0.9, ThermalStatus.LIGHT, ThermalTrend.STABLE), config);
		double frameOnly = GovernorEngine.framePressure(stats(15.0, 18.0, 10, 55.0), config);
		assertTrue(thermalOnly > 0.0);
		assertTrue(frameOnly > 0.0);
	}

	@Test
	void thermalWarningEscalatesDuringFrameSampleWarmUp() {
		GovernorEngine engine = new GovernorEngine();
		GovernorConfig config = config();
		FrameTimeStats warmingUp = stats(3, 11.0, 12.0, 0, 95.0);
		ThermalSnapshot hot = thermal(0.97, 1.05, ThermalStatus.SEVERE, ThermalTrend.WORSENING);

		engine.reset(0L);
		GovernorDecision first = engine.evaluate(hot, warmingUp, config, 1000L);
		GovernorDecision decision = engine.evaluate(hot, warmingUp, config, 5000L);
		assertTrue(first.thermalPressure() > 0.7, "valid thermal pressure is available during warm-up");
		assertEquals(0.0, decision.framePressure(), 0.0001, "unreliable frame pressure stays zero");
		assertEquals(GovernorState.HIGH_PRESSURE, decision.state());
		assertTrue(decision.controlLevel() >= 3, "thermal warning drives the governor without frame warm-up");
		assertTrue(decision.reason().toLowerCase().contains("thermal"));
	}

	@Test
	void insufficientFrameSamplesDoNotCreateFramePressure() {
		GovernorEngine engine = new GovernorEngine();
		GovernorConfig config = config();
		FrameTimeStats badButTooFew = stats(3, 24.0, 40.0, 30, 40.0);

		engine.reset(0L);
		GovernorDecision decision = engine.evaluate(noThermal(), badButTooFew, config, 5000L);
		assertEquals(GovernorState.NORMAL, decision.state());
		assertEquals(0, decision.controlLevel());
		assertEquals(0.0, decision.framePressure(), 0.0001);
	}

	@Test
	void staleUnknownTrendAddsNoWorseningPressure() {
		GovernorConfig config = config();
		ThermalSnapshot freshWorsening = thermal(0.40, Double.NaN, ThermalStatus.NONE, ThermalTrend.WORSENING);
		ThermalSnapshot staleUnknown = thermal(0.40, Double.NaN, ThermalStatus.NONE, ThermalTrend.UNKNOWN);
		double worseningPressure = GovernorEngine.thermalPressure(freshWorsening, config);
		double unknownPressure = GovernorEngine.thermalPressure(staleUnknown, config);
		assertEquals(0.05, worseningPressure - unknownPressure, 0.0001,
				"the worsening bonus depends on a fresh WORSENING trend");
		assertEquals(0.0, unknownPressure, 0.0001,
				"an expired or unknown trend must not contribute thermal pressure");
	}

	@Test
	void singleSpikeDoesNotTriggerAChange() {
		GovernorEngine engine = new GovernorEngine();
		GovernorConfig config = config();
		engine.evaluate(noThermal(), stats(11.0, 12.0, 0, 95.0), config, 1000L);
		GovernorDecision decision = engine.evaluate(noThermal(), stats(40.0, 60.0, 60, 20.0), config, 2000L);
		assertEquals(GovernorState.NORMAL, decision.state());
		assertEquals(0, decision.controlLevel());
	}

	@Test
	void cooldownPreventsRapidLevelChanges() {
		GovernorEngine engine = new GovernorEngine();
		GovernorConfig config = config();
		FrameTimeStats bad = stats(24.0, 40.0, 30, 40.0);
		engine.evaluate(noThermal(), bad, config, 1000L);
		engine.evaluate(noThermal(), bad, config, 2000L);
		GovernorDecision first = engine.evaluate(noThermal(), bad, config, 5000L);
		assertEquals(GovernorState.HIGH_PRESSURE, first.state());
		int level = first.controlLevel();
		// Immediately after the change, nothing may move again.
		GovernorDecision again = engine.evaluate(noThermal(), bad, config, 5100L);
		assertEquals(level, again.controlLevel());
	}

	@Test
	void recoveryRestoresOneLevelPerStepAndEndsAtNormal() {
		GovernorEngine engine = new GovernorEngine();
		GovernorConfig config = config();
		config.recoveryStepMillis = 1000;
		FrameTimeStats bad = stats(24.0, 40.0, 30, 40.0);
		FrameTimeStats healthy = stats(11.0, 12.0, 0, 95.0);
		engine.evaluate(noThermal(), bad, config, 1000L);
		engine.evaluate(noThermal(), bad, config, 2000L);
		GovernorDecision escalated = engine.evaluate(noThermal(), bad, config, 5000L);
		assertTrue(escalated.controlLevel() >= 3);

		GovernorDecision recovering = engine.evaluate(noThermal(), healthy, config, 6000L);
		assertEquals(GovernorState.RECOVERY, recovering.state());
		int level = recovering.controlLevel();

		long now = 7000L;
		int steps = 0;
		while (level > 0 && steps < 10) {
			now += 1000L;
			GovernorDecision step = engine.evaluate(noThermal(), healthy, config, now);
			assertTrue(step.controlLevel() <= level, "recovery never increases the level");
			level = step.controlLevel();
			steps++;
		}
		assertEquals(0, level);
		GovernorDecision done = engine.evaluate(noThermal(), healthy, config, now + 1000L);
		assertEquals(GovernorState.NORMAL, done.state());
		assertEquals(0, done.controlLevel());
	}

	@Test
	void monitoringOnlyReportsAdvisoryLevelButNoControl() {
		GovernorEngine engine = new GovernorEngine();
		GovernorConfig config = config();
		config.monitoringOnly = true;
		FrameTimeStats bad = stats(24.0, 40.0, 30, 40.0);
		engine.evaluate(noThermal(), bad, config, 1000L);
		engine.evaluate(noThermal(), bad, config, 2000L);
		GovernorDecision decision = engine.evaluate(noThermal(), bad, config, 5000L);
		assertEquals(0, decision.controlLevel());
		assertTrue(decision.advisoryLevel() > 0);
	}

	@Test
	void disabledGovernorForcesNormal() {
		GovernorEngine engine = new GovernorEngine();
		GovernorConfig config = config();
		config.governorEnabled = false;
		GovernorDecision decision = engine.evaluate(noThermal(), stats(40.0, 60.0, 40, 20.0), config, 1000L);
		assertEquals(GovernorState.NORMAL, decision.state());
		assertEquals(0, decision.controlLevel());
	}

	@Test
	void headroomPressureIsMonotonic() {
		double low = GovernorEngine.headroomPressure(0.40, 0.75);
		double medium = GovernorEngine.headroomPressure(0.75, 0.75);
		double high = GovernorEngine.headroomPressure(0.98, 0.75);
		assertEquals(0.0, low, 0.0001);
		assertTrue(medium > low);
		assertTrue(high > medium);
		assertTrue(high <= 1.0);
	}

	@Test
	void highPressureEscalatesFromLevel3To4WhileStateStaysTheSame() {
		GovernorEngine engine = new GovernorEngine();
		GovernorConfig config = config();
		config.targetFps = 100;
		config.validate();
		FrameTimeStats highLevel3 = stats(14.5, 14.5, 0, 95.0);
		FrameTimeStats emergency = stats(16.0, 16.0, 0, 95.0);

		engine.reset(0L);
		engine.evaluate(noThermal(), highLevel3, config, 1000L);
		GovernorDecision entered = engine.evaluate(noThermal(), highLevel3, config, 5000L);
		assertEquals(GovernorState.HIGH_PRESSURE, entered.state());
		assertEquals(3, entered.controlLevel());

		// Pressure becomes much worse while the state stays HIGH_PRESSURE.
		GovernorDecision waiting = engine.evaluate(noThermal(), emergency, config, 8500L);
		assertEquals(GovernorState.HIGH_PRESSURE, waiting.state());
		assertEquals(3, waiting.controlLevel(), "cooldown must block an immediate level jump");

		GovernorDecision escalated = engine.evaluate(noThermal(), emergency, config, 17000L);
		assertEquals(GovernorState.HIGH_PRESSURE, escalated.state());
		assertEquals(4, escalated.controlLevel(), "level 4 must be reachable under continued pressure");
	}

	@Test
	void continuedPressureDoesNotFlapTheLevel() {
		GovernorEngine engine = new GovernorEngine();
		GovernorConfig config = config();
		config.targetFps = 100;
		config.validate();
		FrameTimeStats stat = stats(14.5, 14.5, 0, 95.0);
		engine.reset(0L);
		engine.evaluate(noThermal(), stat, config, 1000L);
		GovernorDecision entered = engine.evaluate(noThermal(), stat, config, 5000L);
		assertEquals(3, entered.controlLevel());
		for (long now = 6000L; now <= 30000L; now += 1000L) {
			GovernorDecision decision = engine.evaluate(noThermal(), stat, config, now);
			assertEquals(GovernorState.HIGH_PRESSURE, decision.state());
			assertEquals(3, decision.controlLevel());
		}
	}

	@Test
	void pressureWorseningDuringRecoveryReescalatesAfterRules() {
		GovernorEngine engine = new GovernorEngine();
		GovernorConfig config = config();
		config.targetFps = 100;
		config.validate();
		config.recoveryStepMillis = 1000;
		config.cooldownMillis = 2000;
		FrameTimeStats emergency = stats(16.0, 16.0, 0, 95.0);
		FrameTimeStats healthy = stats(10.0, 10.0, 0, 95.0);

		engine.reset(0L);
		engine.evaluate(noThermal(), emergency, config, 1000L);
		GovernorDecision high = engine.evaluate(noThermal(), emergency, config, 5000L);
		assertEquals(GovernorState.HIGH_PRESSURE, high.state());
		assertEquals(4, high.controlLevel());

		GovernorDecision recovering = engine.evaluate(noThermal(), healthy, config, 6000L);
		assertEquals(GovernorState.RECOVERY, recovering.state());
		GovernorDecision stepped = engine.evaluate(noThermal(), healthy, config, 7000L);
		assertEquals(3, stepped.controlLevel(), "recovery steps down gradually");

		GovernorDecision pressureReturned = engine.evaluate(noThermal(), emergency, config, 7500L);
		assertTrue(pressureReturned.controlLevel() >= 3, "recovery must not abruptly increase workload");
		assertEquals(3, pressureReturned.controlLevel());

		GovernorDecision stillWaiting = engine.evaluate(noThermal(), emergency, config, 10000L);
		assertEquals(3, stillWaiting.controlLevel(), "condition and dwell rules still apply after recovery");

		GovernorDecision reescalated = engine.evaluate(noThermal(), emergency, config, 11500L);
		assertEquals(GovernorState.HIGH_PRESSURE, reescalated.state());
		assertEquals(4, reescalated.controlLevel());
	}

	@Test
	void recoveryFromLevel4ReachesLevelZeroMonotonically() {
		GovernorEngine engine = new GovernorEngine();
		GovernorConfig config = config();
		config.targetFps = 100;
		config.validate();
		config.recoveryStepMillis = 1000;
		FrameTimeStats emergency = stats(16.0, 16.0, 0, 95.0);
		FrameTimeStats healthy = stats(10.0, 10.0, 0, 95.0);

		engine.reset(0L);
		engine.evaluate(noThermal(), emergency, config, 1000L);
		GovernorDecision high = engine.evaluate(noThermal(), emergency, config, 5000L);
		assertEquals(4, high.controlLevel());

		GovernorDecision recovering = engine.evaluate(noThermal(), healthy, config, 6000L);
		assertEquals(GovernorState.RECOVERY, recovering.state());
		assertEquals(4, recovering.controlLevel());
		int previous = 4;
		long now = 7000L;
		int steps = 0;
		while (previous > 0 && steps < 10) {
			GovernorDecision step = engine.evaluate(noThermal(), healthy, config, now);
			assertTrue(step.controlLevel() <= previous, "recovery never increases the level");
			assertTrue(previous - step.controlLevel() <= 1, "recovery steps down one level at a time");
			previous = step.controlLevel();
			now += 1000L;
			steps++;
		}
		assertEquals(0, previous);
		GovernorDecision done = engine.evaluate(noThermal(), healthy, config, now + 1000L);
		assertEquals(GovernorState.NORMAL, done.state());
		assertEquals(0, done.controlLevel());
	}

	@Test
	void effectiveTargetPreventsFlaggingAPlayerCap() {
		GovernorConfig config = config();
		FrameTimeStats sixtyFps = stats(16.67, 16.67, 0, 95.0);
		double againstNinety = GovernorEngine.framePressure(sixtyFps, config, 1000.0 / 90.0);
		double againstPlayerCap = GovernorEngine.framePressure(sixtyFps, config, 1000.0 / 60.0);
		assertTrue(againstNinety > 0.3, "without cap awareness 60 FPS against 90 looks slow");
		assertEquals(0.0, againstPlayerCap, 0.0001, "the player's own 60 FPS cap is the intended target");
	}

	@Test
	void frameTimeReduceFactorCreatesADistinctMiddleThreshold() {
		GovernorConfig config = config();
		double atWatch = GovernorEngine.frameRamp(1.12, config.frameTimeWatchFactor,
				config.frameTimeReduceFactor, config.frameTimeHighFactor);
		double atReduce = GovernorEngine.frameRamp(1.30, config.frameTimeWatchFactor,
				config.frameTimeReduceFactor, config.frameTimeHighFactor);
		double belowHigh = GovernorEngine.frameRamp(1.40, config.frameTimeWatchFactor,
				config.frameTimeReduceFactor, config.frameTimeHighFactor);
		double atHigh = GovernorEngine.frameRamp(1.55, config.frameTimeWatchFactor,
				config.frameTimeReduceFactor, config.frameTimeHighFactor);
		assertEquals(0.0, atWatch, 0.0001);
		assertEquals(0.45, atReduce, 0.0001);
		assertTrue(belowHigh > atReduce && belowHigh < atHigh);
		assertEquals(1.0, atHigh, 0.0001);
	}
}
