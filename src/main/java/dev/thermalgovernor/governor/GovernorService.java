package dev.thermalgovernor.governor;

import net.minecraft.client.MinecraftClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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

	private static GovernorService instance;

	private final GovernorConfig config;
	private final FrameTimeMonitor frameMonitor;
	private final ThermalMonitor thermalMonitor;
	private final GovernorEngine engine = new GovernorEngine();
	private final WorkloadController workload;
	private final MinecraftClient client;

	private int tickCounter;
	private long lastEvaluationMillis;
	private volatile GovernorDecision decision = GovernorDecision.IDLE;
	private String lastAction = "none";

	private GovernorService(MinecraftClient client, GovernorConfig config) {
		this.client = client;
		this.config = config;
		this.frameMonitor = new FrameTimeMonitor(600);
		this.thermalMonitor = new ThermalMonitor(ThermalProviderFactory.create());
		this.workload = new WorkloadController(client);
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
		applyConfigToMonitors();
		thermalMonitor.start();
		LOGGER.info("Thermal & Frame-Time Governor 0.2.0 started; platform {}", ThermalProviderFactory.describePlatform());
	}

	public void applyConfigToMonitors() {
		frameMonitor.setTargetMillis(config.targetFrameMillis());
		frameMonitor.setWindowFrames(config.frameHistoryFrames);
		frameMonitor.setRunning(config.monitorEnabled);
		thermalMonitor.setIntervalMillis(config.thermalPollingIntervalMillis);
		thermalMonitor.setEnabled(config.monitorEnabled);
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
		FrameTimeStats stats = frameMonitor.stats();
		ThermalSnapshot thermal = thermalMonitor.snapshot();

		GovernorDecision next = engine.evaluate(thermal, stats, config, now);
		decision = next;

		if (!config.governorEnabled || config.monitoringOnly) {
			if (workload.hasAdjustments()) {
				String restored = workload.restoreAll();
				if (restored != null) {
					lastAction = restored;
				}
			}
			lastEvaluationMillis = now;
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

	public String lastAction() {
		return lastAction;
	}

	public long lastEvaluationMillis() {
		return lastEvaluationMillis;
	}

	/** Emergency stop: disables governance, restores settings and stops polling. */
	public void emergencyStop() {
		config.governorEnabled = false;
		config.save();
		workload.restoreAll();
		lastAction = "emergency stop: governance disabled, settings restored";
		LOGGER.warn("Emergency stop requested");
	}

	public void shutdown() {
		thermalMonitor.stop();
		workload.restoreBeforeExit();
		LOGGER.info("Thermal & Frame-Time Governor stopped");
	}
}
