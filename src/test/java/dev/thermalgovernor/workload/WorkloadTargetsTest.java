package dev.thermalgovernor.workload;

import org.junit.jupiter.api.Test;

import dev.thermalgovernor.config.GovernorConfig;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkloadTargetsTest {

	private static GovernorConfig config() {
		GovernorConfig config = new GovernorConfig();
		config.validate();
		config.minRenderDistance = 6;
		config.maxRenderDistanceReduction = 8;
		config.targetFps = 90;
		config.minFpsCap = 30;
		return config;
	}

	@Test
	void levelZeroKeepsBaseline() {
		WorkloadTargets targets = WorkloadTargets.compute(12, 120, "all", 1.0, 0, config());
		assertEquals(12, targets.viewDistance());
		assertEquals(120, targets.maxFps());
		assertEquals("all", targets.particles());
		assertEquals(1.0, targets.entityDistanceScaling(), 0.0001);
	}

	@Test
	void levelsReduceProgressively() {
		GovernorConfig config = config();
		WorkloadTargets level1 = WorkloadTargets.compute(12, 120, "all", 1.0, 1, config);
		WorkloadTargets level2 = WorkloadTargets.compute(12, 120, "all", 1.0, 2, config);
		WorkloadTargets level3 = WorkloadTargets.compute(12, 120, "all", 1.0, 3, config);
		WorkloadTargets level4 = WorkloadTargets.compute(12, 120, "all", 1.0, 4, config);

		assertEquals("decreased", level1.particles());
		assertEquals("minimal", level2.particles());
		assertTrue(level3.viewDistance() < level2.viewDistance());
		assertTrue(level4.viewDistance() <= level3.viewDistance());
		assertEquals(0.5, level2.entityDistanceScaling(), 0.0001);
	}

	@Test
	void renderDistanceNeverGoesBelowConfiguredMinimum() {
		GovernorConfig config = config();
		config.minRenderDistance = 8;
		WorkloadTargets targets = WorkloadTargets.compute(10, 120, "all", 1.0, 4, config);
		assertTrue(targets.viewDistance() >= 8);
	}

	@Test
	void renderDistanceReductionRespectsMaximum() {
		GovernorConfig config = config();
		config.maxRenderDistanceReduction = 2;
		WorkloadTargets targets = WorkloadTargets.compute(20, 120, "all", 1.0, 4, config);
		assertTrue(targets.viewDistance() >= 18);
	}

	@Test
	void frameRateLimitIsSupplementaryAndBounded() {
		GovernorConfig config = config();
		WorkloadTargets level2 = WorkloadTargets.compute(12, 260, "all", 1.0, 2, config);
		assertEquals(260, level2.maxFps(), "mild levels do not touch the frame-rate limit");

		WorkloadTargets level4 = WorkloadTargets.compute(12, 260, "all", 1.0, 4, config);
		assertTrue(level4.maxFps() < 260);
		assertTrue(level4.maxFps() >= config.minFpsCap);
	}

	@Test
	void lowBaselineCapIsNeverRaised() {
		GovernorConfig config = config();
		WorkloadTargets targets = WorkloadTargets.compute(12, 40, "all", 1.0, 4, config);
		assertTrue(targets.maxFps() <= 40);
	}

	@Test
	void disabledCategoriesKeepBaseline() {
		GovernorConfig config = config();
		config.controlParticles = false;
		config.controlEntityDistance = false;
		config.controlRenderDistance = false;
		config.controlFpsCap = false;
		WorkloadTargets targets = WorkloadTargets.compute(12, 60, "all", 1.0, 4, config);
		assertEquals(12, targets.viewDistance());
		assertEquals(60, targets.maxFps());
		assertEquals("all", targets.particles());
		assertEquals(1.0, targets.entityDistanceScaling(), 0.0001);
	}

	@Test
	void alreadyMinimalParticlesAreNotMadeLighter() {
		WorkloadTargets targets = WorkloadTargets.compute(12, 60, "minimal", 0.5, 2, config());
		assertEquals("minimal", targets.particles());
		assertEquals(0.5, targets.entityDistanceScaling(), 0.0001);
	}

	@Test
	void viewDistanceStaysInsideOptionRange() {
		WorkloadTargets targets = WorkloadTargets.compute(2, 60, "all", 1.0, 4, config());
		assertTrue(targets.viewDistance() >= 2);
		assertTrue(targets.viewDistance() <= 32);
	}
}
