package dev.thermalgovernor.governor;

import net.minecraft.client.MinecraftClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.thermalgovernor.ThermalFrameGovernor;
import dev.thermalgovernor.config.GovernorConfig;
import dev.thermalgovernor.platform.ThermalProviderFactory;
import dev.thermalgovernor.telemetry.ThermalMonitor;
import dev.thermalgovernor.telemetry.ThermalSnapshot;
import dev.thermalgovernor.telemetry.frame.FrameTimeMonitor;
import dev.thermalgovernor.telemetry.frame.FrameTimeStats;
import dev.thermalgovernor.workload.WorkloadController;

/**
 * Wires frame telemetry, thermal telemetry, the decision engine and workload control together.
 *
 * <p>Frame sampling happens on the render thread. Evaluation happens once every
 * {@link #EVALUATE_EVERY_TICKS} client ticks (four times per second), never per frame. Thermal
 * polling runs on its own daemon thread.</p>
 */
public final class GovernorService {
	private static final Logger LOGGER = LoggerFactory.getLogger("thermal-frame-governor");
	public static final int EVALUATE_EVERY_TICKS = 10;
	private static final long DIAGNOSTIC_INTERVAL_MILLIS = 5000L;

	private static GovernorService instance;

	private final GovernorConfig config;
	private final FrameTimeMonitor frameMonitor;
	private final ThermalMonitor thermalMonitor;
	private final GovernorEngine engine = new GovernorEngine();
	private final WorkloadController workload;
	private final MinecraftClient client;

	private int tickCounter;
	private long lastEvaluationMillis;
	private long lastDiagnosticLogMillis;
	private volatile GovernorDecision decision = GovernorDecision.IDLE;
	private volatile EffectiveFpsTarget effectiveTarget;
	private String lastAction = "none";

	private GovernorService(MinecraftClient client, GovernorConfig config) {
		this.client = client;
		this.config = config;
		this.frameMonitor = new FrameTimeMonitor(600);
		this.thermalMonitor = new ThermalMonitor(ThermalProviderFactory.create());
		this.workload = new WorkloadController(client);
		this.effectiveTarget = EffectiveFpsTarget.compute(config.targetFps, 0, false, 0);
	}

	public static GovernorService create(MinecraftClient client, GovernorConfig config) {
		instance = new GovernorService(client, config);
		instance.start();
		return instance;
	}

	public static GovernorService get() {
		return instance;
	}

	private void start() {
		config.validate();
		workload.captureBaseline();
		applyConfigToMonitors();
		thermalMonitor.start();
		LOGGER.info("Thermal & Frame-Time Governor {} started; platform {}",
				ThermalFrameGovernor.MOD_VERSION, ThermalProviderFactory.describePlatform());
	}

	/**
	 * Applies config changes immediately to the monitoring services and to the workload.
	 * Must be called on the client thread.
	 */
	public void applyConfigToMonitors() {
		refreshEffectiveTarget();
		frameMonitor.setTargetMillis(effectiveTarget.frameMillis());
		frameMonitor.setWindowFrames(config.frameHistoryFrames);
		frameMonitor.setRunning(config.monitorEnabled);
		thermalMonitor.setIntervalMillis(config.thermalPollingIntervalMillis);
		thermalMonitor.setEnabled(config.monitorEnabled);

		long now = System.currentTimeMillis();
		if (!config.monitorEnabled) {
			String restored = workload.restoreAll();
			if (restored != null) {
				lastAction = restored;
			}
			engine.reset(now);
			decision = new GovernorDecision(GovernorState.NORMAL, 0, 0, "monitoring disabled", 0.0, 0.0);
			return;
		}

		String disabledRestored = workload.restoreDisabledControls(config);
		if (disabledRestored != null) {
			lastAction = disabledRestored;
		}
		if (!config.governorEnabled) {
			if (workload.hasAdjustments()) {
				String restored = workload.restoreAll();
				if (restored != null) {
					lastAction = restored;
				}
			}
			engine.reset(now);
			decision = new GovernorDecision(GovernorState.NORMAL, 0, 0, "automatic governance is off", 0.0, 0.0);
			return;
		}
		if (config.monitoringOnly) {
			if (workload.hasAdjustments()) {
				String restored = workload.restoreAll();
				if (restored != null) {
					lastAction = restored;
				}
			}
			return;
		}
		int level = decision.controlLevel();
		if (level > 0) {
			String action = workload.applyLevel(level, config);
			if (action != null) {
				lastAction = action;
			}
		}
	}

	/** Reads the player's real cap, VSync and display refresh rate on the client thread. */
	private void refreshEffectiveTarget() {
		int configuredCap = workload.configuredMaxFps();
		boolean vsync = false;
		int refreshRate = 0;
		if (client != null) {
			try {
				if (client.options != null && client.options.getEnableVsync() != null) {
					vsync = Boolean.TRUE.equals(client.options.getEnableVsync().getValue());
				}
			} catch (Throwable throwable) {
				LOGGER.debug("Could not read VSync option: {}", throwable.toString());
			}
			try {
				if (client.getWindow() != null) {
					refreshRate = client.getWindow().getRefreshRate();
				}
			} catch (Throwable throwable) {
				LOGGER.debug("Could not read display refresh rate: {}", throwable.toString());
				refreshRate = 0;
			}
		}
		effectiveTarget = EffectiveFpsTarget.compute(config.targetFps, configuredCap, vsync, refreshRate);
	}

	/** Called from the client render hook, once per frame. */
	public void onFrame() {
		frameMonitor.onFrame(System.nanoTime());
	}

	/** Called from the client tick hook. */
	public void onTick() {
		frameMonitor.onTick(System.nanoTime());
		if (!config.monitorEnabled) {
			return;
		}
		tickCounter++;
		if (tickCounter % EVALUATE_EVERY_TICKS != 0) {
			return;
		}
		evaluate();
	}

	private void evaluate() {
		long now = System.currentTimeMillis();
		refreshEffectiveTarget();
		FrameTimeStats stats = frameMonitor.stats();
		ThermalSnapshot thermal = thermalMonitor.snapshot();

		GovernorDecision next = engine.evaluate(thermal, stats, config, now, effectiveTarget.frameMillis());
		decision = next;

		if (!config.governorEnabled || config.monitoringOnly) {
			if (workload.hasAdjustments()) {
				String restored = workload.restoreAll();
				if (restored != null) {
					lastAction = restored;
				}
			}
			lastEvaluationMillis = now;
			logDiagnosticsIfEnabled(now, stats, thermal);
			return;
		}

		int targetLevel = next.controlLevel();
		if (targetLevel != workload.appliedLevel()) {
			String action = workload.applyLevel(targetLevel, config);
			if (action != null) {
				lastAction = action;
			}
		}
		lastEvaluationMillis = now;
		logDiagnosticsIfEnabled(now, stats, thermal);
	}

	private void logDiagnosticsIfEnabled(long now, FrameTimeStats stats, ThermalSnapshot thermal) {
		if (!config.diagnosticLogging || now - lastDiagnosticLogMillis < DIAGNOSTIC_INTERVAL_MILLIS) {
			return;
		}
		lastDiagnosticLogMillis = now;
		GovernorDecision current = decision;
		LOGGER.info("diagnostic: state={} level={} thermalPressure={} framePressure={} effectiveTarget={} "
						+ "thermalAvailable={} targetAgeMs={} provider={} applied={}",
				current.state(), current.controlLevel(),
				String.format(java.util.Locale.ROOT, "%.2f", current.thermalPressure()),
				String.format(java.util.Locale.ROOT, "%.2f", current.framePressure()),
				effectiveTarget.summary(), thermal.available(), thermal.ageMillis(),
				thermal.providerName(), workload.describeApplied());
	}

	public GovernorConfig config() {
		return config;
	}

	public FrameTimeMonitor frameMonitor() {
		return frameMonitor;
	}

	public ThermalMonitor thermalMonitor() {
		return thermalMonitor;
	}

	public WorkloadController workload() {
		return workload;
	}

	public GovernorDecision decision() {
		return decision;
	}

	public EffectiveFpsTarget effectiveTarget() {
		return effectiveTarget;
	}

	public String lastAction() {
		return lastAction;
	}

	public long lastEvaluationMillis() {
		return lastEvaluationMillis;
	}

	/** Emergency stop: disables governance and restores settings. Monitoring keeps running. */
	public void emergencyStop() {
		config.governorEnabled = false;
		config.save();
		String restored = workload.restoreAll();
		long now = System.currentTimeMillis();
		engine.reset(now);
		decision = new GovernorDecision(GovernorState.NORMAL, 0, 0, "emergency stop", 0.0, 0.0);
		lastAction = restored != null ? "emergency stop: " + restored
				: "emergency stop: governance disabled, no settings needed restoring";
		LOGGER.warn("Emergency stop requested");
	}

	public void shutdown() {
		thermalMonitor.stop();
		workload.restoreBeforeExit();
		LOGGER.info("Thermal & Frame-Time Governor stopped");
	}
}
