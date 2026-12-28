package dev.thermalgovernor.workload;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.GameOptions;
import net.minecraft.client.option.SimpleOption;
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

	private final MinecraftClient client;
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
		this.client = client;
	}

	public void captureBaseline() {
		if (baselineCaptured || client == null || client.options == null) {
			return;
		}
		GameOptions options = client.options;
		baselineViewDistance = options.viewDistance.getValue();
		baselineMaxFps = options.maxFps.getValue();
		baselineParticles = options.particles.getValue();
		baselineEntityScaling = options.entityDistanceScaling.getValue();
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
		if (client == null || client.options == null) {
			return null;
		}
		if (level <= 0) {
			appliedLevel = 0;
			return restoreAll();
		}
		captureBaseline();

		WorkloadTargets targets = WorkloadTargets.compute(baselineViewDistance, baselineMaxFps,
				baselineParticles.name().toLowerCase(Locale.ROOT), baselineEntityScaling, level, config);

		List<String> changes = new ArrayList<>(4);
		GameOptions options = client.options;

		ParticlesMode wantedParticles = toMode(targets.particles());
		if (config.controlParticles && wantedParticles != options.particles.getValue()) {
			if (!particlesChanged || wantedParticles == appliedParticles) {
				ParticlesMode current = options.particles.getValue();
				options.particles.setValue(wantedParticles);
				appliedParticles = wantedParticles;
				particlesChanged = true;
				changes.add("particles " + current.name().toLowerCase(Locale.ROOT) + " -> "
						+ wantedParticles.name().toLowerCase(Locale.ROOT));
			}
		}

		double wantedEntity = targets.entityDistanceScaling();
		if (config.controlEntityDistance && Math.abs(wantedEntity - options.entityDistanceScaling.getValue()) > 1.0E-4) {
			if (!entityChanged || Math.abs(wantedEntity - appliedEntityScaling) < 1.0E-4) {
				double current = options.entityDistanceScaling.getValue();
				double clamped = Math.max(0.5, Math.min(1.0, wantedEntity));
				options.entityDistanceScaling.setValue(clamped);
				appliedEntityScaling = clamped;
				entityChanged = true;
				changes.add(String.format(Locale.ROOT, "entity distance %.2f -> %.2f", current, clamped));
			}
		}

		int wantedView = Math.max(2, Math.min(MAX_VIEW_DISTANCE, targets.viewDistance()));
		if (config.controlRenderDistance && wantedView != options.viewDistance.getValue()) {
			if (!viewChanged || wantedView == appliedViewDistance) {
				int current = options.viewDistance.getValue();
				options.viewDistance.setValue(wantedView);
				appliedViewDistance = wantedView;
				viewChanged = true;
				changes.add("render distance " + current + " -> " + wantedView);
			}
		}

		int wantedFps = targets.maxFps();
		if (config.controlFpsCap && wantedFps != options.maxFps.getValue()) {
			if (!fpsChanged || wantedFps == appliedMaxFps) {
				int current = options.maxFps.getValue();
				options.maxFps.setValue(wantedFps);
				appliedMaxFps = wantedFps;
				fpsChanged = true;
				changes.add("frame-rate limit " + current + " -> " + wantedFps);
			}
		}

		appliedLevel = level;
		if (changes.isEmpty()) {
			return null;
		}
		lastAction = "level " + level + ": " + String.join("; ", changes);
		LOGGER.info("{}", lastAction);
		return lastAction;
	}

	/**
	 * Restores every value the governor changed, but only when the player did not change it
	 * in the meantime.
	 *
	 * @return description of what was restored, or {@code null} when nothing was
	 */
	public String restoreAll() {
		if (!baselineCaptured || client == null || client.options == null) {
			return null;
		}
		GameOptions options = client.options;
		List<String> restored = new ArrayList<>(4);

		if (particlesChanged) {
			if (options.particles.getValue() == appliedParticles) {
				options.particles.setValue(baselineParticles);
				restored.add("particles -> " + baselineParticles.name().toLowerCase(Locale.ROOT));
			}
			particlesChanged = false;
		}
		if (entityChanged) {
			if (Math.abs(options.entityDistanceScaling.getValue() - appliedEntityScaling) < 1.0E-4) {
				options.entityDistanceScaling.setValue(baselineEntityScaling);
				restored.add(String.format(Locale.ROOT, "entity distance -> %.2f", baselineEntityScaling));
			}
			entityChanged = false;
		}
		if (viewChanged) {
			if (options.viewDistance.getValue() == appliedViewDistance) {
				options.viewDistance.setValue(baselineViewDistance);
				restored.add("render distance -> " + baselineViewDistance);
			}
			viewChanged = false;
		}
		if (fpsChanged) {
			if (options.maxFps.getValue() == appliedMaxFps) {
				options.maxFps.setValue(baselineMaxFps);
				restored.add("frame-rate limit -> " + baselineMaxFps);
			}
			fpsChanged = false;
		}

		appliedLevel = 0;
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
			if (client != null && client.options != null) {
				client.options.write();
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

	private boolean equalsMode(ParticlesMode a, ParticlesMode b) {
		return Objects.equals(a, b);
	}
}
