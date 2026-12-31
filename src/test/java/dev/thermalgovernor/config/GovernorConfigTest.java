package dev.thermalgovernor.config;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GovernorConfigTest {

	@Test
	void defaultsAreValid() {
		GovernorConfig config = new GovernorConfig();
		assertTrue(!config.validate(), "defaults need no clamping");
		assertEquals(90, config.targetFps);
		assertEquals(1000, config.thermalPollingIntervalMillis);
		assertEquals(11.11, config.targetFrameMillis(), 0.01);
	}

	@Test
	void pollingIsClampedToAndroidGuidance() {
		GovernorConfig config = new GovernorConfig();
		config.thermalPollingIntervalMillis = 100;
		config.validate();
		assertTrue(config.thermalPollingIntervalMillis >= 1000);
	}

	@Test
	void nonsenseValuesAreClamped() {
		GovernorConfig config = new GovernorConfig();
		config.targetFps = 0;
		config.watchHeadroom = 4.0;
		config.frameHistoryFrames = 1;
		config.recoveryStepMillis = 1;
		config.hudScale = 99.0;
		config.hudPosition = null;
		assertTrue(config.validate());
		assertTrue(config.targetFps >= 20);
		assertTrue(config.watchHeadroom <= 0.98);
		assertTrue(config.frameHistoryFrames >= 30);
		assertTrue(config.recoveryStepMillis >= 2000);
		assertTrue(config.hudScale <= 2.5);
		assertEquals("TOP_LEFT", config.hudPosition);
	}

	@Test
	void thresholdsStayOrdered() {
		GovernorConfig config = new GovernorConfig();
		config.frameTimeWatchFactor = 2.0;
		config.frameTimeReduceFactor = 1.05;
		config.frameTimeHighFactor = 1.10;
		config.validate();
		assertTrue(config.frameTimeReduceFactor >= config.frameTimeWatchFactor);
		assertTrue(config.frameTimeHighFactor >= config.frameTimeReduceFactor);
	}

	@Test
	void renderDistanceLimitsAreValid() {
		GovernorConfig config = new GovernorConfig();
		config.minRenderDistance = 99;
		config.maxRenderDistanceReduction = -4;
		config.validate();
		assertTrue(config.minRenderDistance <= 32);
		assertTrue(config.maxRenderDistanceReduction >= 0);
	}

	@Test
	void hudDefaultsAreEnabledAtTopLeft() {
		GovernorConfig config = new GovernorConfig();
		assertTrue(config.validate() == false);
		assertTrue(config.hudEnabled, "new installations show the HUD by default");
		assertEquals("TOP_LEFT", config.hudPosition, "default HUD position is top-left");
		assertEquals(1.0, config.hudScale, 0.0001);
		assertTrue(config.hudShowFps);
		assertTrue(config.hudShowFrameInterval);
		assertTrue(config.hudShowThermal);
		assertTrue(config.hudShowHeadroom);
		assertTrue(config.hudShowForecast);
		assertTrue(config.hudShowLevel);
	}

	@Test
	void legacyConfigWithoutHudFieldsGetsSensibleHudDefaults() {
		Gson gson = new Gson();
		GovernorConfig loaded = gson.fromJson("{\"targetFps\":75,\"governorEnabled\":false}", GovernorConfig.class);
		assertFalse(loaded.validate(), "HUD defaults must be valid without clamping");
		assertEquals(75, loaded.targetFps, "existing value is kept");
		assertFalse(loaded.governorEnabled, "existing value is kept");
		assertTrue(loaded.hudEnabled, "missing hudEnabled defaults to true");
		assertEquals("TOP_LEFT", loaded.hudPosition, "missing hudPosition defaults to TOP_LEFT");
		assertTrue(loaded.hudShowFps);
		assertTrue(loaded.hudShowThermal);
	}

	@Test
	void savedHudPreferencesSurviveJsonRoundTripAndRestart() {
		Gson gson = new Gson();
		GovernorConfig original = new GovernorConfig();
		original.hudEnabled = false;
		original.hudPosition = "BOTTOM_RIGHT";
		original.hudScale = 1.35;
		original.hudShowFps = false;
		original.hudShowFrameInterval = false;
		original.hudShowThermal = true;
		original.hudShowHeadroom = false;
		original.hudShowForecast = false;
		original.hudShowLevel = false;

		GovernorConfig loaded = gson.fromJson(gson.toJson(original), GovernorConfig.class);
		assertFalse(loaded.validate(), "saved HUD preferences need no clamping");
		assertFalse(loaded.hudEnabled, "disabled HUD preference survives");
		assertEquals("BOTTOM_RIGHT", loaded.hudPosition, "repositioned HUD preference survives");
		assertEquals(1.35, loaded.hudScale, 0.0001);
		assertFalse(loaded.hudShowFps);
		assertFalse(loaded.hudShowFrameInterval);
		assertTrue(loaded.hudShowThermal);
		assertFalse(loaded.hudShowHeadroom);
		assertFalse(loaded.hudShowForecast);
		assertFalse(loaded.hudShowLevel);
	}

	@Test
	void hidingHudDoesNotDisableMonitoringOrGovernance() {
		GovernorConfig config = new GovernorConfig();
		config.hudEnabled = false;
		assertTrue(config.validate() == false);
		assertTrue(config.monitorEnabled, "HUD visibility is independent from monitoring");
		assertTrue(config.governorEnabled, "HUD visibility is independent from governance");
	}

	@Test
	void invalidHudPositionIsNormalised() {
		GovernorConfig config = new GovernorConfig();
		config.hudPosition = "MIDDLE_UNKNOWN";
		assertTrue(config.validate());
		assertEquals("TOP_LEFT", config.hudPosition);
	}

	@Test
	void existingConfigurationValuesSurviveJsonMigration() {
		Gson gson = new Gson();
		GovernorConfig original = new GovernorConfig();
		original.targetFps = 75;
		original.frameTimeWatchFactor = 1.10;
		original.frameTimeReduceFactor = 1.40;
		original.frameTimeHighFactor = 1.80;
		original.spikeCountThreshold = 9;
		original.minStabilityPercent = 70.0;
		original.minStateMillis = 3000;
		original.diagnosticLogging = true;
		original.controlParticles = false;
		original.hudScale = 1.5;

		String json = gson.toJson(original);
		GovernorConfig loaded = gson.fromJson(json, GovernorConfig.class);

		assertFalse(loaded.validate(), "valid stored values need no clamping");
		assertEquals(75, loaded.targetFps);
		assertEquals(1.10, loaded.frameTimeWatchFactor, 0.0001);
		assertEquals(1.40, loaded.frameTimeReduceFactor, 0.0001);
		assertEquals(1.80, loaded.frameTimeHighFactor, 0.0001);
		assertEquals(9, loaded.spikeCountThreshold);
		assertEquals(70.0, loaded.minStabilityPercent, 0.0001);
		assertEquals(3000, loaded.minStateMillis);
		assertTrue(loaded.diagnosticLogging);
		assertFalse(loaded.controlParticles);
		assertEquals(1.5, loaded.hudScale, 0.0001);
	}
}
