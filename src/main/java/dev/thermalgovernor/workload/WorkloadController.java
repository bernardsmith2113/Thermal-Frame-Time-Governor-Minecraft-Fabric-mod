package dev.thermalgovernor.workload;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.GameOptions;
import net.minecraft.particle.ParticlesMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.thermalgovernor.config.GovernorConfig;

/**
 * Applies and restores the governor's workload adjustments through normal Minecraft options.
 *
 * <p>Safety rules:</p>
 * <ul>
 *   <li>the player's baseline is recorded once, before the first change;</li>
 *   <li>a value is only restored when it still equals the value the governor applied, so manual
 *       changes made while the governor was active are never overwritten;</li>
 *   <li>every value is clamped into the range the option accepts;</li>
 *   <li>only client render-side options are touched: particles, entity distance scaling,
 *       render distance and the frame-rate limit. Nothing else.</li>
 * </ul>
 *
 * <p>Must be called on the client thread.</p>
 */
public final class WorkloadController {
	private static final Logger LOGGER = LoggerFactory.getLogger("thermal-frame-governor/workload");
	private static final int MAX_VIEW_DISTANCE = 32;

	private final WorkloadOptions options;
	private boolean baselineCaptured;
	private int baselineViewDistance;
	private int baselineMaxFps;
	private ParticlesMode baselineParticles;
	private double baselineEntityScaling;

	private int appliedViewDistance;
	private int appliedMaxFps;
	private ParticlesMode appliedParticles;
	private double appliedEntityScaling;

	private boolean particlesChanged;
	private boolean entityChanged;
	private boolean viewChanged;
	private boolean fpsChanged;

	private int appliedLevel;
	private String lastAction = "no adjustments yet";
	private String lastRestore = "nothing restored yet";

	public WorkloadController(MinecraftClient client) {
		this(new ClientWorkloadOptions(client));
	}

	WorkloadController(WorkloadOptions options) {
		this.options = options;
	}

	public void captureBaseline() {
		if (baselineCaptured || !options.available()) {
			return;
		}
		baselineViewDistance = options.viewDistance();
		baselineMaxFps = options.maxFps();
		baselineParticles = options.particles();
		baselineEntityScaling = options.entityDistanceScaling();
		appliedViewDistance = baselineViewDistance;
		appliedMaxFps = baselineMaxFps;
		appliedParticles = baselineParticles;
		appliedEntityScaling = baselineEntityScaling;
		baselineCaptured = true;
		LOGGER.info("Baseline captured: viewDistance={}, maxFps={}, particles={}, entityDistanceScaling={}",
				baselineViewDistance, baselineMaxFps, baselineParticles, baselineEntityScaling);
	}

	/**
	 * Applies the workload targets for a level.
	 *
	 * @return a description of the changes performed, or {@code null} when nothing changed
	 */
	public String applyLevel(int level, GovernorConfig config) {
		if (!options.available()) {
			return null;
		}
		if (level <= 0) {
			appliedLevel = 0;
			return restoreAll();
		}
		captureBaseline();
		restoreDisabledControls(config);

		WorkloadTargets targets = WorkloadTargets.compute(baselineViewDistance, baselineMaxFps,
				baselineParticles.name().toLowerCase(Locale.ROOT), baselineEntityScaling, level, config);

		List<String> changes = new ArrayList<>(4);

		applyParticles(config, targets, changes);
		applyEntityDistance(config, targets, changes);
		applyRenderDistance(config, targets, changes);
		applyFpsCap(config, targets, changes);

		appliedLevel = level;
		if (changes.isEmpty()) {
			return null;
		}
		lastAction = "level " + level + ": " + String.join("; ", changes);
		LOGGER.info("{}", lastAction);
		return lastAction;
	}

	/**
	 * Applies one category only when the governor still owns it, or when it has not been changed
	 * since the baseline was captured. Ownership is checked against the actual current option
	 * value, not against the newly desired value. A manual player change releases ownership and
	 * is never overwritten.
	 */
	private void applyParticles(GovernorConfig config, WorkloadTargets targets, List<String> changes) {
		if (!config.controlParticles) {
			return;
		}
		ParticlesMode current = options.particles();
		ParticlesMode wanted = toMode(targets.particles());
		if (particlesChanged) {
			if (current != appliedParticles) {
				particlesChanged = false;
				return;
			}
			if (current == wanted) {
				return;
			}
			options.setParticles(wanted);
			appliedParticles = wanted;
			changes.add("particles " + current.name().toLowerCase(Locale.ROOT) + " -> "
					+ wanted.name().toLowerCase(Locale.ROOT));
			return;
		}
		if (current != baselineParticles || current == wanted) {
			return;
		}
		options.setParticles(wanted);
		appliedParticles = wanted;
		particlesChanged = true;
		changes.add("particles " + current.name().toLowerCase(Locale.ROOT) + " -> "
				+ wanted.name().toLowerCase(Locale.ROOT));
	}

	private void applyEntityDistance(GovernorConfig config, WorkloadTargets targets, List<String> changes) {
		if (!config.controlEntityDistance) {
			return;
		}
		double current = options.entityDistanceScaling();
		double wanted = Math.max(0.5, Math.min(1.0, targets.entityDistanceScaling()));
		if (entityChanged) {
			if (Math.abs(current - appliedEntityScaling) >= 1.0E-4) {
				entityChanged = false;
				return;
			}
			if (Math.abs(current - wanted) < 1.0E-4) {
				return;
			}
			options.setEntityDistanceScaling(wanted);
			appliedEntityScaling = wanted;
			changes.add(String.format(Locale.ROOT, "entity distance %.2f -> %.2f", current, wanted));
			return;
		}
		if (Math.abs(current - baselineEntityScaling) >= 1.0E-4 || Math.abs(current - wanted) < 1.0E-4) {
			return;
		}
		options.setEntityDistanceScaling(wanted);
		appliedEntityScaling = wanted;
		entityChanged = true;
		changes.add(String.format(Locale.ROOT, "entity distance %.2f -> %.2f", current, wanted));
	}

	private void applyRenderDistance(GovernorConfig config, WorkloadTargets targets, List<String> changes) {
		if (!config.controlRenderDistance) {
			return;
		}
		int current = options.viewDistance();
		int wanted = Math.max(2, Math.min(MAX_VIEW_DISTANCE, targets.viewDistance()));
		if (viewChanged) {
			if (current != appliedViewDistance) {
				viewChanged = false;
				return;
			}
			if (current == wanted) {
				return;
			}
			options.setViewDistance(wanted);
			appliedViewDistance = wanted;
			changes.add("render distance " + current + " -> " + wanted);
			return;
		}
		if (current != baselineViewDistance || current == wanted) {
			return;
		}
		options.setViewDistance(wanted);
		appliedViewDistance = wanted;
		viewChanged = true;
		changes.add("render distance " + current + " -> " + wanted);
	}

	private void applyFpsCap(GovernorConfig config, WorkloadTargets targets, List<String> changes) {
		if (!config.controlFpsCap) {
			return;
		}
		int current = options.maxFps();
		int wanted = targets.maxFps();
		if (fpsChanged) {
			if (current != appliedMaxFps) {
				fpsChanged = false;
				return;
			}
			if (current == wanted) {
				return;
			}
			options.setMaxFps(wanted);
			appliedMaxFps = wanted;
			changes.add("frame-rate limit " + current + " -> " + wanted);
			return;
		}
		if (current != baselineMaxFps || current == wanted) {
			return;
		}
		options.setMaxFps(wanted);
		appliedMaxFps = wanted;
		fpsChanged = true;
		changes.add("frame-rate limit " + current + " -> " + wanted);
	}

	/**
	 * Restores every value the governor changed, but only when the player did not change it
	 * in the meantime.
	 *
	 * @return description of what was restored, or {@code null} when nothing was
	 */
	public String restoreAll() {
		if (!options.available()) {
			return null;
		}
		List<String> restored = new ArrayList<>(4);
		restoreParticles(restored);
		restoreEntityDistance(restored);
		restoreRenderDistance(restored);
		restoreFpsCap(restored);
		appliedLevel = 0;
		return finishRestore(restored);
	}

	/**
	 * Restores only the categories whose control toggle was switched off. Uses the same safety
	 * rule as {@link #restoreAll()}: manual player changes are never overwritten.
	 *
	 * @return description of what was restored, or {@code null} when nothing was
	 */
	public String restoreDisabledControls(GovernorConfig config) {
		if (config == null || !options.available()) {
			return null;
		}
		List<String> restored = new ArrayList<>(4);
		if (!config.controlParticles) {
			restoreParticles(restored);
		}
		if (!config.controlEntityDistance) {
			restoreEntityDistance(restored);
		}
		if (!config.controlRenderDistance) {
			restoreRenderDistance(restored);
		}
		if (!config.controlFpsCap) {
			restoreFpsCap(restored);
		}
		if (!hasAdjustments()) {
			appliedLevel = 0;
		}
		return finishRestore(restored);
	}

	private void restoreParticles(List<String> restored) {
		if (!particlesChanged) {
			return;
		}
		if (options.particles() == appliedParticles) {
			options.setParticles(baselineParticles);
			restored.add("particles -> " + baselineParticles.name().toLowerCase(Locale.ROOT));
		}
		particlesChanged = false;
	}

	private void restoreEntityDistance(List<String> restored) {
		if (!entityChanged) {
			return;
		}
		if (Math.abs(options.entityDistanceScaling() - appliedEntityScaling) < 1.0E-4) {
			options.setEntityDistanceScaling(baselineEntityScaling);
			restored.add(String.format(Locale.ROOT, "entity distance -> %.2f", baselineEntityScaling));
		}
		entityChanged = false;
	}

	private void restoreRenderDistance(List<String> restored) {
		if (!viewChanged) {
			return;
		}
		if (options.viewDistance() == appliedViewDistance) {
			options.setViewDistance(baselineViewDistance);
			restored.add("render distance -> " + baselineViewDistance);
		}
		viewChanged = false;
	}

	private void restoreFpsCap(List<String> restored) {
		if (!fpsChanged) {
			return;
		}
		if (options.maxFps() == appliedMaxFps) {
			options.setMaxFps(baselineMaxFps);
			restored.add("frame-rate limit -> " + baselineMaxFps);
		}
		fpsChanged = false;
	}

	private String finishRestore(List<String> restored) {
		if (restored.isEmpty()) {
			return null;
		}
		lastRestore = "restored " + String.join("; ", restored);
		LOGGER.info("{}", lastRestore);
		return lastRestore;
	}

	/** Restores on shutdown and writes the options file once. */
	public void restoreBeforeExit() {
		restoreAll();
		try {
			if (options.available()) {
				options.write();
			}
		} catch (Throwable throwable) {
			LOGGER.debug("Options write failed: {}", throwable.toString());
		}
	}

	private static ParticlesMode toMode(String value) {
		if (value == null) {
			return ParticlesMode.ALL;
		}
		return switch (value.toLowerCase(Locale.ROOT)) {
			case "minimal" -> ParticlesMode.MINIMAL;
			case "decreased" -> ParticlesMode.DECREASED;
			default -> ParticlesMode.ALL;
		};
	}

	public int appliedLevel() {
		return appliedLevel;
	}

	public boolean hasAdjustments() {
		return particlesChanged || entityChanged || viewChanged || fpsChanged;
	}

	public String lastAction() {
		return lastAction;
	}

	public String lastRestore() {
		return lastRestore;
	}

	public boolean baselineCaptured() {
		return baselineCaptured;
	}

	public int baselineViewDistance() {
		return baselineViewDistance;
	}

	public int baselineMaxFps() {
		return baselineMaxFps;
	}

	public ParticlesMode baselineParticles() {
		return baselineParticles;
	}

	public double baselineEntityScaling() {
		return baselineEntityScaling;
	}

	/**
	 * The player's own configured frame-rate limit, captured before the governor changed it.
	 * This prevents the governor from using its own reduced cap as the next frame-time target.
	 */
	public int configuredMaxFps() {
		if (baselineCaptured) {
			return baselineMaxFps;
		}
		return options.available() ? options.maxFps() : 0;
	}

	/** Short description of the Minecraft settings the governor currently modifies. */
	public String describeApplied() {
		if (!hasAdjustments()) {
			return "none";
		}
		List<String> parts = new ArrayList<>(4);
		if (particlesChanged) {
			parts.add("particles=" + options.particles().name().toLowerCase(Locale.ROOT));
		}
		if (entityChanged) {
			parts.add(String.format(Locale.ROOT, "entity=%.2f", options.entityDistanceScaling()));
		}
		if (viewChanged) {
			parts.add("render=" + options.viewDistance());
		}
		if (fpsChanged) {
			parts.add("fps=" + options.maxFps());
		}
		return String.join(", ", parts);
	}

	public String describeBaseline() {
		return String.format(Locale.ROOT, "view %d, fps %d, particles %s, entity %.2f",
				baselineViewDistance, baselineMaxFps,
				baselineParticles == null ? "?" : baselineParticles.name().toLowerCase(Locale.ROOT),
				baselineEntityScaling);
	}

	@Override
	public String toString() {
		return "WorkloadController[level=" + appliedLevel + ", adjustments=" + hasAdjustments()
				+ ", baseline=" + (baselineCaptured ? describeBaseline() : "not captured") + "]";
	}

	/** Adapter for the real Minecraft client options. */
	private static final class ClientWorkloadOptions implements WorkloadOptions {
		private final MinecraftClient client;

		private ClientWorkloadOptions(MinecraftClient client) {
			this.client = client;
		}

		private GameOptions gameOptions() {
			return client == null ? null : client.options;
		}

		@Override
		public boolean available() {
			return gameOptions() != null;
		}

		@Override
		public int viewDistance() {
			return gameOptions().viewDistance.getValue();
		}

		@Override
		public void setViewDistance(int value) {
			gameOptions().viewDistance.setValue(value);
		}

		@Override
		public int maxFps() {
			return gameOptions().maxFps.getValue();
		}

		@Override
		public void setMaxFps(int value) {
			gameOptions().maxFps.setValue(value);
		}

		@Override
		public ParticlesMode particles() {
			return gameOptions().particles.getValue();
		}

		@Override
		public void setParticles(ParticlesMode value) {
			gameOptions().particles.setValue(value);
		}

		@Override
		public double entityDistanceScaling() {
			return gameOptions().entityDistanceScaling.getValue();
		}

		@Override
		public void setEntityDistanceScaling(double value) {
			gameOptions().entityDistanceScaling.setValue(value);
		}

		@Override
		public void write() {
			gameOptions().write();
		}
	}
}
