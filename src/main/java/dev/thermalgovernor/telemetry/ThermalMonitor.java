package dev.thermalgovernor.telemetry;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Polls a {@link ThermalProvider} on its own daemon thread and keeps the latest
 * {@link ThermalSnapshot} plus a short headroom history for the trend.
 *
 * <p>Android documents thermal headroom as a once-per-second signal, so the minimum interval
 * is clamped to one second. Polling never happens on the render thread.</p>
 */
public final class ThermalMonitor {
	private static final Logger LOGGER = LoggerFactory.getLogger("thermal-frame-governor/thermal");
	private static final int HISTORY_SIZE = 12;
	private static final double TREND_THRESHOLD = 0.03;

	private final ThermalProvider provider;
	private final double[] history = new double[HISTORY_SIZE];
	private int historyCount;
	private int historyIndex;
	private long sequence;

	private volatile ThermalSnapshot snapshot;
	private volatile long intervalMillis = 1000L;
	private volatile boolean enabled = true;
	private ScheduledExecutorService executor;

	public ThermalMonitor(ThermalProvider provider) {
		this.provider = provider;
		this.snapshot = ThermalSnapshot.unavailable(provider.name(), "not polled yet");
	}

	public void start() {
		if (executor != null) {
			return;
		}
		executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
			Thread thread = new Thread(runnable, "thermal-governor-poll");
			thread.setDaemon(true);
			thread.setPriority(Thread.MIN_PRIORITY);
			return thread;
		});
		executor.execute(this::openAndPollOnce);
		scheduleNext();
	}

	private void openAndPollOnce() {
		boolean opened = false;
		try {
			opened = provider.open();
		} catch (Throwable throwable) {
			LOGGER.warn("Thermal provider {} failed to open: {}", provider.name(), throwable.toString());
		}
		if (!opened) {
			publishUnavailable(provider.unavailableReason() != null ? provider.unavailableReason() : "provider unavailable");
			return;
		}
		pollOnce();
	}

	private void scheduleNext() {
		ScheduledExecutorService current = executor;
		if (current == null || current.isShutdown()) {
			return;
		}
		long delay = Math.max(1000L, intervalMillis);
		current.schedule(this::pollSafely, delay, TimeUnit.MILLISECONDS);
	}

	private void pollSafely() {
		try {
			pollOnce();
		} catch (Throwable throwable) {
			LOGGER.debug("Thermal poll failed: {}", throwable.toString());
			publishUnavailable("poll error: " + throwable.getClass().getSimpleName());
		} finally {
			scheduleNext();
		}
	}

	private void pollOnce() {
		if (!enabled) {
			return;
		}
		ThermalReading reading = provider.read();
		if (reading == null || !reading.isAvailable()) {
			publishUnavailable(provider.unavailableReason() != null ? provider.unavailableReason() : "no data");
			return;
		}

		double headroom = ThermalReading.sanitizeHeadroom(reading.currentHeadroom());
		if (!Double.isNaN(headroom)) {
			history[historyIndex] = headroom;
			historyIndex = (historyIndex + 1) % HISTORY_SIZE;
			if (historyCount < HISTORY_SIZE) {
				historyCount++;
			}
		}

		snapshot = new ThermalSnapshot(
				true,
				provider.name(),
				null,
				reading.status(),
			headroom,
				ThermalReading.sanitizeHeadroom(reading.forecastHeadroom()),
				trend(),
				reading.sampledAtMillis() > 0 ? reading.sampledAtMillis() : System.currentTimeMillis(),
				++sequence
		);
	}

	private void publishUnavailable(String reason) {
		if (!enabled) {
			return;
		}
		ThermalSnapshot previous = snapshot;
		snapshot = new ThermalSnapshot(false, provider.name(), reason, null, Double.NaN, Double.NaN,
				ThermalTrend.UNKNOWN, System.currentTimeMillis(), ++sequence);
		if (previous == null || previous.available()) {
			LOGGER.info("Thermal telemetry unavailable: {}", reason);
		}
	}

	/** Trend of headroom: rising, falling or stable over the recent samples. */
	private ThermalTrend trend() {
		if (historyCount < 3) {
			return ThermalTrend.UNKNOWN;
		}
		int newestIndex = (historyIndex - 1 + HISTORY_SIZE) % HISTORY_SIZE;
		int oldestIndex = (historyIndex - historyCount + HISTORY_SIZE) % HISTORY_SIZE;
		double newest = history[newestIndex];
		int span = Math.min(4, historyCount - 1);
		int referenceIndex = (historyIndex - 1 - span + HISTORY_SIZE * 2) % HISTORY_SIZE;
		double reference = history[referenceIndex];
		double delta = newest - reference;
		if (delta > TREND_THRESHOLD) {
			return ThermalTrend.WORSENING;
		}
		if (delta < -TREND_THRESHOLD) {
			return ThermalTrend.IMPROVING;
		}
		double oldest = history[oldestIndex];
		if (newest - oldest > TREND_THRESHOLD) {
			return ThermalTrend.WORSENING;
		}
		if (newest - oldest < -TREND_THRESHOLD) {
			return ThermalTrend.IMPROVING;
		}
		return ThermalTrend.STABLE;
	}

	public ThermalSnapshot snapshot() {
		return snapshot;
	}

	public String providerName() {
		return provider.name();
	}

	public void setIntervalMillis(long millis) {
		this.intervalMillis = Math.max(1000L, millis);
	}

	public long intervalMillis() {
		return intervalMillis;
	}

	public void setEnabled(boolean enabled) {
		this.enabled = enabled;
		if (!enabled) {
			publishUnavailable("thermal monitoring disabled");
		}
	}

	public boolean isEnabled() {
		return enabled;
	}

	/** Stops the polling thread and releases the native manager. */
	public void stop() {
		ScheduledExecutorService current = executor;
		executor = null;
		if (current != null) {
			current.shutdownNow();
			try {
				current.awaitTermination(1, TimeUnit.SECONDS);
			} catch (InterruptedException interrupted) {
				Thread.currentThread().interrupt();
			}
		}
		try {
			provider.close();
		} catch (Throwable throwable) {
			LOGGER.debug("Thermal provider close failed: {}", throwable.toString());
		}
	}
}
