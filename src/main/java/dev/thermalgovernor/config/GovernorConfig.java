package dev.thermalgovernor.config;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;

import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Persistent configuration, stored as JSON in {@code config/thermal-frame-governor.json}.
 *
 * <p>Every field is clamped by {@link #validate()} so a hand-edited file cannot produce
 * nonsense values such as a zero target frame rate.</p>
 */
public final class GovernorConfig {
	private static final Logger LOGGER = LoggerFactory.getLogger("thermal-frame-governor/config");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final String FILE_NAME = "thermal-frame-governor.json";

	// Monitoring.
	public boolean monitorEnabled = true;
	public int thermalPollingIntervalMillis = 1000;
	public int frameHistoryFrames = 240;
	public boolean diagnosticLogging = false;

	// Governor.
	public boolean governorEnabled = true;
	public boolean monitoringOnly = false;
	public int targetFps = 90;
	public int aggressiveness = 1;
	public double watchHeadroom = 0.75;
	public double forecastWatchHeadroom = 0.85;
	public double frameTimeWatchFactor = 1.12;
	public double frameTimeReduceFactor = 1.30;
	public double frameTimeHighFactor = 1.55;
	public int spikeCountThreshold = 6;
	public double minStabilityPercent = 65.0;
	public int minConditionMillis = 2500;
	public int minStateMillis = 4000;
	public int cooldownMillis = 12000;
	public int recoveryStepMillis = 15000;

	// Workload controls.
	public boolean controlParticles = true;
	public boolean controlEntityDistance = true;
	public boolean controlRenderDistance = true;
	public boolean controlFpsCap = true;
	public int minRenderDistance = 6;
	public int maxRenderDistanceReduction = 8;
	public int minFpsCap = 30;

	// HUD.
	public boolean hudEnabled = true;
	public String hudPosition = "TOP_LEFT";
	public double hudScale = 1.0;
	public boolean hudShowFps = true;
	public boolean hudShowFrameInterval = true;
	public boolean hudShowThermal = true;
	public boolean hudShowHeadroom = true;
	public boolean hudShowForecast = true;
	public boolean hudShowLevel = true;

	public double targetFrameMillis() {
		return 1000.0 / Math.max(1, targetFps);
	}

	/** Clamps every field into a usable range. Returns true when something changed. */
	public boolean validate() {
		boolean changed = false;
		if (thermalPollingIntervalMillis < 1000 || thermalPollingIntervalMillis > 10000) {
			thermalPollingIntervalMillis = clamp(thermalPollingIntervalMillis, 1000, 10000);
			changed = true;
		}
		if (frameHistoryFrames < 30 || frameHistoryFrames > 600) {
			frameHistoryFrames = clamp(frameHistoryFrames, 30, 600);
			changed = true;
		}
		if (targetFps < 20 || targetFps > 360) {
			targetFps = clamp(targetFps, 20, 360);
			changed = true;
		}
		if (aggressiveness < 0 || aggressiveness > 2) {
			aggressiveness = clamp(aggressiveness, 0, 2);
			changed = true;
		}
		if (watchHeadroom < 0.30 || watchHeadroom > 0.98) {
			watchHeadroom = clamp(watchHeadroom, 0.30, 0.98);
			changed = true;
		}
		if (forecastWatchHeadroom < watchHeadroom || forecastWatchHeadroom > 1.5) {
			forecastWatchHeadroom = Math.max(watchHeadroom, Math.min(forecastWatchHeadroom, 1.5));
			changed = true;
		}
		if (frameTimeWatchFactor < 1.02 || frameTimeWatchFactor > 2.0) {
			frameTimeWatchFactor = clamp(frameTimeWatchFactor, 1.02, 2.0);
			changed = true;
		}
		if (frameTimeReduceFactor < frameTimeWatchFactor || frameTimeReduceFactor > 3.0) {
			frameTimeReduceFactor = Math.max(frameTimeWatchFactor, Math.min(frameTimeReduceFactor, 3.0));
			changed = true;
		}
		if (frameTimeHighFactor < frameTimeReduceFactor || frameTimeHighFactor > 5.0) {
			frameTimeHighFactor = Math.max(frameTimeReduceFactor, Math.min(frameTimeHighFactor, 5.0));
			changed = true;
		}
		if (spikeCountThreshold < 1 || spikeCountThreshold > 200) {
			spikeCountThreshold = clamp(spikeCountThreshold, 1, 200);
			changed = true;
		}
		if (minStabilityPercent < 10.0 || minStabilityPercent > 100.0) {
			minStabilityPercent = clamp(minStabilityPercent, 10.0, 100.0);
			changed = true;
		}
		if (minConditionMillis < 500 || minConditionMillis > 30000) {
			minConditionMillis = clamp(minConditionMillis, 500, 30000);
			changed = true;
		}
		if (minStateMillis < 500 || minStateMillis > 60000) {
			minStateMillis = clamp(minStateMillis, 500, 60000);
			changed = true;
		}
		if (cooldownMillis < 1000 || cooldownMillis > 120000) {
			cooldownMillis = clamp(cooldownMillis, 1000, 120000);
			changed = true;
		}
		if (recoveryStepMillis < 2000 || recoveryStepMillis > 180000) {
			recoveryStepMillis = clamp(recoveryStepMillis, 2000, 180000);
			changed = true;
		}
		if (minRenderDistance < 2 || minRenderDistance > 32) {
			minRenderDistance = clamp(minRenderDistance, 2, 32);
			changed = true;
		}
		if (maxRenderDistanceReduction < 0 || maxRenderDistanceReduction > 24) {
			maxRenderDistanceReduction = clamp(maxRenderDistanceReduction, 0, 24);
			changed = true;
		}
		if (minFpsCap < 15 || minFpsCap > 240) {
			minFpsCap = clamp(minFpsCap, 15, 240);
			changed = true;
		}
		if (hudScale < 0.5 || hudScale > 2.5) {
			hudScale = clamp(hudScale, 0.5, 2.5);
			changed = true;
		}
		if (!isValidHudPosition(hudPosition)) {
			hudPosition = "TOP_LEFT";
			changed = true;
		}
		return changed;
	}

	private static boolean isValidHudPosition(String position) {
		return "TOP_LEFT".equals(position) || "TOP_RIGHT".equals(position)
				|| "BOTTOM_LEFT".equals(position) || "BOTTOM_RIGHT".equals(position);
	}

	private static int clamp(int value, int min, int max) {
		return Math.max(min, Math.min(max, value));
	}

	private static double clamp(double value, double min, double max) {
		if (Double.isNaN(value)) {
			return min;
		}
		return Math.max(min, Math.min(max, value));
	}

	public static GovernorConfig load() {
		Path path = path();
		if (!Files.exists(path)) {
			GovernorConfig config = new GovernorConfig();
			config.save();
			return config;
		}
		try (Reader reader = Files.newBufferedReader(path)) {
			GovernorConfig config = GSON.fromJson(reader, GovernorConfig.class);
			if (config == null) {
				config = new GovernorConfig();
			}
			if (config.validate()) {
				config.save();
			}
			return config;
		} catch (IOException | JsonParseException exception) {
			LOGGER.warn("Could not read config, using defaults: {}", exception.toString());
			GovernorConfig config = new GovernorConfig();
			config.save();
			return config;
		}
	}

	public void save() {
		Path path = path();
		try {
			Files.createDirectories(path.getParent());
			try (Writer writer = Files.newBufferedWriter(path)) {
				GSON.toJson(this, writer);
			}
		} catch (IOException exception) {
			LOGGER.warn("Could not save config: {}", exception.toString());
		}
	}

	private static Path path() {
		return FabricLoader.getInstance().getConfigDir().resolve(FILE_NAME);
	}
}
