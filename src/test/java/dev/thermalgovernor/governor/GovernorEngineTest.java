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
		return new FrameTimeStats(120, averageMillis, averageMillis * 2, onePercentLowMillis, 2.0, stability, spikes,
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
}
