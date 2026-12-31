package dev.thermalgovernor.workload;

import org.junit.jupiter.api.Test;

import dev.thermalgovernor.config.GovernorConfig;
import dev.thermalgovernor.governor.EffectiveFpsTarget;
import net.minecraft.particle.ParticlesMode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkloadControllerTest {

	private static final class FakeOptions implements WorkloadOptions {
		int viewDistance = 12;
		int maxFps = 60;
		ParticlesMode particles = ParticlesMode.ALL;
		double entityDistanceScaling = 1.0;
		int writes;

		@Override
		public boolean available() {
			return true;
		}

		@Override
		public int viewDistance() {
			return viewDistance;
		}

		@Override
		public void setViewDistance(int value) {
			viewDistance = value;
		}

		@Override
		public int maxFps() {
			return maxFps;
		}

		@Override
		public void setMaxFps(int value) {
			maxFps = value;
		}

		@Override
		public ParticlesMode particles() {
			return particles;
		}

		@Override
		public void setParticles(ParticlesMode value) {
			particles = value;
		}

		@Override
		public double entityDistanceScaling() {
			return entityDistanceScaling;
		}

		@Override
		public void setEntityDistanceScaling(double value) {
			entityDistanceScaling = value;
		}

		@Override
		public void write() {
			writes++;
		}
	}

	private static GovernorConfig config() {
		GovernorConfig config = new GovernorConfig();
		config.validate();
		return config;
	}

	private static GovernorConfig configWithTargetFps(int targetFps) {
		GovernorConfig config = config();
		config.targetFps = targetFps;
		config.validate();
		return config;
	}

	@Test
	void escalatesThroughAllWorkloadLevelsFromBaseline() {
		FakeOptions options = new FakeOptions();
		options.maxFps = 120;
		WorkloadController controller = new WorkloadController(options);
		GovernorConfig config = configWithTargetFps(100);

		controller.applyLevel(1, config);
		assertEquals(11, options.viewDistance, "level 1 render distance");
		assertEquals(120, options.maxFps, "level 1 keeps the player's cap");
		assertEquals(ParticlesMode.DECREASED, options.particles, "level 1 particles");
		assertEquals(0.75, options.entityDistanceScaling, 0.0001, "level 1 entity distance");
		assertEquals(1, controller.appliedLevel());

		controller.applyLevel(2, config);
		assertEquals(10, options.viewDistance, "level 2 render distance");
		assertEquals(120, options.maxFps, "level 2 keeps the player's cap");
		assertEquals(ParticlesMode.MINIMAL, options.particles, "level 2 particles");
		assertEquals(0.50, options.entityDistanceScaling, 0.0001, "level 2 entity distance");
		assertEquals(2, controller.appliedLevel());

		controller.applyLevel(3, config);
		assertEquals(8, options.viewDistance, "level 3 render distance");
		assertEquals(75, options.maxFps, "level 3 cap is 75% of target");
		assertEquals(ParticlesMode.MINIMAL, options.particles, "level 3 particles");
		assertEquals(0.50, options.entityDistanceScaling, 0.0001, "level 3 entity distance");
		assertEquals(3, controller.appliedLevel());

		controller.applyLevel(4, config);
		assertEquals(6, options.viewDistance, "level 4 render distance hits the floor");
		assertEquals(60, options.maxFps, "level 4 cap is 60% of target");
		assertEquals(ParticlesMode.MINIMAL, options.particles, "level 4 particles");
		assertEquals(0.50, options.entityDistanceScaling, 0.0001, "level 4 entity distance");
		assertEquals(4, controller.appliedLevel());
	}

	@Test
	void recoversThroughAllWorkloadLevelsToOriginalSettings() {
		FakeOptions options = new FakeOptions();
		options.maxFps = 120;
		WorkloadController controller = new WorkloadController(options);
		GovernorConfig config = configWithTargetFps(100);

		controller.applyLevel(4, config);
		assertEquals(6, options.viewDistance);
		assertEquals(60, options.maxFps);
		assertEquals(ParticlesMode.MINIMAL, options.particles);
		assertEquals(0.50, options.entityDistanceScaling, 0.0001);

		controller.applyLevel(3, config);
		assertEquals(8, options.viewDistance, "level 4 -> 3 render distance");
		assertEquals(75, options.maxFps, "level 4 -> 3 frame-rate limit");
		assertEquals(ParticlesMode.MINIMAL, options.particles);
		assertEquals(0.50, options.entityDistanceScaling, 0.0001);

		controller.applyLevel(2, config);
		assertEquals(10, options.viewDistance, "level 3 -> 2 render distance");
		assertEquals(120, options.maxFps, "level 3 -> 2 restores the player's cap");
		assertEquals(ParticlesMode.MINIMAL, options.particles);
		assertEquals(0.50, options.entityDistanceScaling, 0.0001);

		controller.applyLevel(1, config);
		assertEquals(11, options.viewDistance, "level 2 -> 1 render distance");
		assertEquals(120, options.maxFps);
		assertEquals(ParticlesMode.DECREASED, options.particles, "level 2 -> 1 particles");
		assertEquals(0.75, options.entityDistanceScaling, 0.0001, "level 2 -> 1 entity distance");

		String restored = controller.applyLevel(0, config);
		assertNotNull(restored);
		assertEquals(12, options.viewDistance, "level 1 -> 0 restores render distance");
		assertEquals(120, options.maxFps, "level 1 -> 0 restores the frame-rate limit");
		assertEquals(ParticlesMode.ALL, options.particles, "level 1 -> 0 restores particles");
		assertEquals(1.0, options.entityDistanceScaling, 0.0001, "level 1 -> 0 restores entity distance");
		assertEquals(0, controller.appliedLevel());
		assertFalse(controller.hasAdjustments());
	}

	@Test
	void manualChangeIsKeptDuringEscalationAndRestore() {
		FakeOptions options = new FakeOptions();
		options.maxFps = 120;
		WorkloadController controller = new WorkloadController(options);
		GovernorConfig config = configWithTargetFps(100);

		controller.applyLevel(1, config);
		options.viewDistance = 30; // player changes render distance by hand

		controller.applyLevel(2, config);
		assertEquals(30, options.viewDistance, "escalation must not overwrite the manual render distance");
		assertEquals(ParticlesMode.MINIMAL, options.particles, "other categories still escalate");
		assertEquals(0.50, options.entityDistanceScaling, 0.0001);
		assertEquals(120, options.maxFps);

		controller.applyLevel(3, config);
		assertEquals(30, options.viewDistance, "stronger level still keeps the manual value");
		assertEquals(75, options.maxFps, "frame-rate limit still escalates independently");

		controller.restoreAll();
		assertEquals(30, options.viewDistance, "restore must leave the manual render distance untouched");
		assertEquals(120, options.maxFps, "governor-owned frame-rate limit is restored");
		assertEquals(ParticlesMode.ALL, options.particles);
		assertEquals(1.0, options.entityDistanceScaling, 0.0001);
		assertFalse(controller.hasAdjustments());
	}

	@Test
	void manualFpsChangeIsKeptWhenEscalatingAndRestoring() {
		FakeOptions options = new FakeOptions();
		options.maxFps = 120;
		WorkloadController controller = new WorkloadController(options);
		GovernorConfig config = configWithTargetFps(100);

		controller.applyLevel(4, config);
		assertEquals(60, options.maxFps);
		options.maxFps = 144; // player manually raises the cap

		controller.applyLevel(4, config);
		assertEquals(144, options.maxFps, "manual frame-rate limit must not be overwritten");
		assertEquals(6, options.viewDistance, "other categories remain governed");

		controller.restoreAll();
		assertEquals(144, options.maxFps, "restore must leave the manual cap untouched");
		assertEquals(12, options.viewDistance);
	}

	@Test
	void disablingAndReenablingCategoryRestoresAndResumesFromBaseline() {
		FakeOptions options = new FakeOptions();
		options.maxFps = 120;
		WorkloadController controller = new WorkloadController(options);
		GovernorConfig config = configWithTargetFps(100);

		controller.applyLevel(4, config);
		assertEquals(ParticlesMode.MINIMAL, options.particles);
		assertEquals(6, options.viewDistance);
		assertEquals(60, options.maxFps);
		assertEquals(0.50, options.entityDistanceScaling, 0.0001);

		config.controlParticles = false;
		String restored = controller.restoreDisabledControls(config);
		assertTrue(restored != null && restored.contains("particles"));
		assertEquals(ParticlesMode.ALL, options.particles, "only particles are restored");
		assertEquals(6, options.viewDistance);
		assertEquals(60, options.maxFps);
		assertEquals(0.50, options.entityDistanceScaling, 0.0001);

		config.controlParticles = true;
		controller.applyLevel(4, config);
		assertEquals(ParticlesMode.MINIMAL, options.particles, "re-enabled category resumes control");
		assertEquals(6, options.viewDistance, "other categories remain uniform");
		assertEquals(60, options.maxFps);
		assertEquals(0.50, options.entityDistanceScaling, 0.0001);
		assertEquals(12, controller.baselineViewDistance(), "baseline was not corrupted");
		assertEquals(120, controller.baselineMaxFps(), "baseline was not corrupted");
		assertEquals(ParticlesMode.ALL, controller.baselineParticles(), "baseline was not corrupted");
		assertEquals(1.0, controller.baselineEntityScaling(), 0.0001, "baseline was not corrupted");

		controller.restoreAll();
		assertEquals(12, options.viewDistance);
		assertEquals(120, options.maxFps);
		assertEquals(ParticlesMode.ALL, options.particles);
		assertEquals(1.0, options.entityDistanceScaling, 0.0001);
	}

	@Test
	void disablingMonitoringRestoresAllGovernorChangesSafely() {
		FakeOptions options = new FakeOptions();
		WorkloadController controller = new WorkloadController(options);
		GovernorConfig config = config();

		controller.applyLevel(4, config);
		assertTrue(controller.hasAdjustments());
		assertTrue(options.viewDistance < 12);
		assertTrue(options.maxFps < 60);
		assertEquals(ParticlesMode.MINIMAL, options.particles);
		assertEquals(0.5, options.entityDistanceScaling, 0.0001);

		String restored = controller.restoreAll();
		assertTrue(restored != null && restored.contains("restored"));
		assertEquals(12, options.viewDistance);
		assertEquals(60, options.maxFps);
		assertEquals(ParticlesMode.ALL, options.particles);
		assertEquals(1.0, options.entityDistanceScaling, 0.0001);
		assertFalse(controller.hasAdjustments());
		assertEquals(0, controller.appliedLevel());
	}

	@Test
	void manualPlayerChangesAreNeverOverwrittenByRestore() {
		FakeOptions options = new FakeOptions();
		WorkloadController controller = new WorkloadController(options);
		GovernorConfig config = config();

		controller.applyLevel(4, config);
		options.viewDistance = 4;
		options.maxFps = 100;
		controller.restoreAll();

		assertEquals(4, options.viewDistance, "manual render distance change must be kept");
		assertEquals(100, options.maxFps, "manual frame-rate limit change must be kept");
		assertEquals(ParticlesMode.ALL, options.particles);
		assertEquals(1.0, options.entityDistanceScaling, 0.0001);
	}

	@Test
	void disablingOneWorkloadToggleRestoresOnlyThatCategory() {
		FakeOptions options = new FakeOptions();
		WorkloadController controller = new WorkloadController(options);
		GovernorConfig config = config();

		controller.applyLevel(4, config);
		int heldViewDistance = options.viewDistance;
		int heldMaxFps = options.maxFps;

		config.controlParticles = false;
		String restored = controller.restoreDisabledControls(config);
		assertTrue(restored != null && restored.contains("particles"));
		assertEquals(ParticlesMode.ALL, options.particles, "only particles should be restored");
		assertEquals(heldViewDistance, options.viewDistance);
		assertEquals(heldMaxFps, options.maxFps);
		assertEquals(0.5, options.entityDistanceScaling, 0.0001);
		assertTrue(controller.hasAdjustments());

		config.controlRenderDistance = false;
		controller.restoreDisabledControls(config);
		assertEquals(12, options.viewDistance, "render distance restored when its toggle is off");
		assertEquals(heldMaxFps, options.maxFps);
		assertEquals(0.5, options.entityDistanceScaling, 0.0001);
	}

	@Test
	void manualChangeIsKeptWhenItsToggleIsDisabled() {
		FakeOptions options = new FakeOptions();
		WorkloadController controller = new WorkloadController(options);
		GovernorConfig config = config();

		controller.applyLevel(4, config);
		options.viewDistance = 5;
		config.controlRenderDistance = false;
		controller.restoreDisabledControls(config);
		assertEquals(5, options.viewDistance);
	}

	@Test
	void configuredCapIsNotReplacedByGovernorAppliedCap() {
		FakeOptions options = new FakeOptions();
		WorkloadController controller = new WorkloadController(options);
		GovernorConfig config = config();
		config.targetFps = 90;
		config.validate();

		controller.applyLevel(4, config);
		assertTrue(options.maxFps < 60, "governor applies a reduced cap");
		assertEquals(60, controller.configuredMaxFps(), "effective target uses player's original cap");

		EffectiveFpsTarget target = EffectiveFpsTarget.compute(90, controller.configuredMaxFps(), false, 0);
		assertEquals(60, target.effectiveFps());
		assertEquals(1000.0 / 60.0, target.frameMillis(), 0.001);
	}

	@Test
	void reenabledCategoryIsReappliedOnNextConfigApplication() {
		FakeOptions options = new FakeOptions();
		WorkloadController controller = new WorkloadController(options);
		GovernorConfig config = config();

		controller.applyLevel(4, config);
		config.controlParticles = false;
		controller.restoreDisabledControls(config);
		assertEquals(ParticlesMode.ALL, options.particles);

		config.controlParticles = true;
		controller.applyLevel(4, config);
		assertEquals(ParticlesMode.MINIMAL, options.particles);
	}
}
