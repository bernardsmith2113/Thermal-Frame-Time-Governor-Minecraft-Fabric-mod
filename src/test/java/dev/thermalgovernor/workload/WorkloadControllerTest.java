package dev.thermalgovernor.workload;

import org.junit.jupiter.api.Test;

import dev.thermalgovernor.config.GovernorConfig;
import dev.thermalgovernor.governor.EffectiveFpsTarget;
import net.minecraft.particle.ParticlesMode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
