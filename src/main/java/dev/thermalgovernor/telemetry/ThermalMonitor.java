package dev.thermalgovernor.telemetry;

import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Polls a {@link ThermalProvider} on its own daemon thread and keeps the latest
 * {@link ThermalSnapshot} plus a short headroom history for the trend.
 *
 * <p>Android documents thermal headroom as a once-per-second signal, so the polling interval
 * is clamped to the configured minimum (one second by default). Polling never happens on the
 * render thread.</p>
 *
 * <p>Provider lifecycle is handled here: if opening fails, or a read fails and makes the
 * provider unusable, the monitor retries opening with bounded exponential backoff instead of
 * retrying every poll interval. Retry state resets after a successful reading. Shutdown stops
 * rescheduling and never frees provider resources while a native call may still be running.</p>
 */
public final class ThermalMonitor {
	private static final Logger LOGGER = LoggerFactory.getLogger("thermal-frame-governor/thermal");
	private static final int HISTORY_SIZE = 12;
	private static final double TREND_THRESHOLD = 0.03;
	private static final long DEFAULT_MIN_INTERVAL_MILLIS = 1000L;
	private static final long DEFAULT_RETRY_BASE_MILLIS = 1000L;
	private static final long DEFAULT_RETRY_MAX_MILLIS = 60000L;
	private static final long DEFAULT_STOP_WAIT_MILLIS = 1000L;

	private final ThermalProvider provider;
	private final double[] history = new double[HISTORY_SIZE];
	private final long minIntervalMillis;
	private final long retryBaseMillis;
	private final long retryMaxMillis;
	private final long stopWaitMillis;
	private final Object lifecycleLock = new Object();
	private final Object providerLock = new Object();

	private int historyCount;
	private int historyIndex;
	private long sequence;

	private volatile ThermalSnapshot snapshot;
	private volatile long intervalMillis = 1000L;
	private volatile boolean enabled = true;
	private volatile boolean stopped = true;

	private ScheduledExecutorService executor;
	private ScheduledFuture<?> pending;
	private long generation;
	private long retryDelayMillis;
	private boolean providerClosed;
	private boolean workerActive;

	public ThermalMonitor(ThermalProvider provider) {
		this(provider, DEFAULT_MIN_INTERVAL_MILLIS, DEFAULT_RETRY_BASE_MILLIS, DEFAULT_RETRY_MAX_MILLIS,
				DEFAULT_STOP_WAIT_MILLIS);
	}

	/** Testable constructor with shorter timing bounds. */
	ThermalMonitor(ThermalProvider provider, long minIntervalMillis, long retryBaseMillis, long retryMaxMillis,
			long stopWaitMillis) {
		this.provider = provider;
		this.minIntervalMillis = Math.max(1L, minIntervalMillis);
		this.retryBaseMillis = Math.max(1L, retryBaseMillis);
		this.retryMaxMillis = Math.max(this.retryBaseMillis, retryMaxMillis);
		this.stopWaitMillis = Math.max(1L, stopWaitMillis);
		this.retryDelayMillis = this.retryBaseMillis;
		this.snapshot = ThermalSnapshot.unavailable(provider.name(), "not polled yet");
	}

	public void start() {
		synchronized (lifecycleLock) {
			if (executor != null) {
				return;
			}
			stopped = false;
			providerClosed = false;
			retryDelayMillis = retryBaseMillis;
			executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
				Thread thread = new Thread(runnable, "thermal-governor-poll");
				thread.setDaemon(true);
				thread.setPriority(Thread.MIN_PRIORITY);
				return thread;
			});
			if (enabled) {
				scheduleNextLocked(0L);
			} else {
				publishUnavailable("thermal monitoring disabled");
			}
		}
	}

	private void scheduleNextLocked(long delayMillis) {
		if (stopped || executor == null || !enabled) {
			return;
		}
		long gen = ++generation;
		if (pending != null) {
			pending.cancel(false);
		}
		try {
			pending = executor.schedule(() -> pollTask(gen), Math.max(0L, delayMillis), TimeUnit.MILLISECONDS);
		} catch (RejectedExecutionException rejected) {
			pending = null;
			LOGGER.debug("Thermal poll reschedule rejected after shutdown");
		}
	}

	private void pollTask(long gen) {
		synchronized (lifecycleLock) {
			if (stopped || gen != generation || !enabled) {
				return;
			}
			workerActive = true;
		}

		long nextDelay = Math.max(minIntervalMillis, intervalMillis);
		try {
			boolean opened = ensureOpen();
			if (!opened) {
				nextDelay = nextRetryDelay();
			} else {
				ThermalReading reading = readProvider();
				if (reading != null && reading.isAvailable()) {
					publishReading(reading);
					resetRetry();
					nextDelay = Math.max(minIntervalMillis, intervalMillis);
				} else {
					String reason = provider.unavailableReason();
					if (reason == null || reason.isBlank()) {
						reason = "no data";
					}
					publishUnavailable(reason + " (will retry)");
					nextDelay = nextRetryDelay();
				}
			}
		} catch (Throwable throwable) {
			LOGGER.debug("Thermal poll failed: {}", throwable.toString());
			publishUnavailable("poll error: " + throwable.getClass().getSimpleName() + " (will retry)");
			nextDelay = nextRetryDelay();
		}

		boolean closeNow = false;
		synchronized (lifecycleLock) {
			workerActive = false;
			if (stopped) {
				closeNow = true;
			} else if (enabled && gen == generation) {
				scheduleNextLocked(nextDelay);
			}
		}
		if (closeNow) {
			closeProviderSafely();
		}
	}

	private boolean ensureOpen() {
		synchronized (providerLock) {
			if (stopped) {
				return false;
			}
			if (provider.isUsable()) {
				return true;
			}
			boolean opened;
			try {
				opened = provider.open();
			} catch (Throwable throwable) {
				LOGGER.warn("Thermal provider {} failed to open: {}", provider.name(), throwable.toString());
				opened = false;
			}
			if (!opened) {
				String reason = provider.unavailableReason();
				if (reason == null || reason.isBlank()) {
					reason = "provider unavailable";
				}
				publishUnavailable(reason + " (will retry)");
				return false;
			}
			return true;
		}
	}

	private ThermalReading readProvider() {
		synchronized (providerLock) {
			if (stopped) {
				return null;
			}
			return provider.read();
		}
	}

	private long nextRetryDelay() {
		long delay = Math.max(minIntervalMillis, retryDelayMillis);
		retryDelayMillis = Math.min(retryMaxMillis, Math.max(retryBaseMillis, retryDelayMillis * 2L));
		return delay;
	}

	private void resetRetry() {
		retryDelayMillis = retryBaseMillis;
	}

	/** Called with {@link #providerLock} held. */
	private void publishReading(ThermalReading reading) {
		if (!enabled) {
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
		this.intervalMillis = Math.max(minIntervalMillis, millis);
	}

	public long intervalMillis() {
		return intervalMillis;
	}

	public void setEnabled(boolean enabled) {
		ScheduledFuture<?> toCancel = null;
		boolean scheduleNow = false;
		synchronized (lifecycleLock) {
			if (this.enabled == enabled) {
				if (!enabled) {
					publishUnavailable("thermal monitoring disabled");
				}
				return;
			}
			this.enabled = enabled;
			if (!enabled) {
				generation++;
				if (pending != null) {
					toCancel = pending;
					pending = null;
				}
				publishUnavailable("thermal monitoring disabled");
			} else {
				resetRetry();
				if (executor != null && !stopped) {
					scheduleNow = true;
				}
			}
			if (scheduleNow) {
				scheduleNextLocked(0L);
			}
		}
		if (toCancel != null) {
			toCancel.cancel(false);
		}
	}

	public boolean isEnabled() {
		return enabled;
	}

	/** True while the monitor has a live executor (after start, before stop). */
	public boolean isRunning() {
		synchronized (lifecycleLock) {
			return executor != null && !stopped;
		}
	}

	/**
	 * Stops polling and releases the provider resources after no native call can be running.
	 * Safe to call more than once. If a poll call does not finish within the wait period, the
	 * provider is closed by the worker when that call returns instead of being freed
	 * concurrently.
	 */
	public void stop() {
		ScheduledExecutorService current;
		ScheduledFuture<?> toCancel;
		synchronized (lifecycleLock) {
			stopped = true;
			generation++;
			current = executor;
			executor = null;
			toCancel = pending;
			pending = null;
		}
		if (toCancel != null) {
			toCancel.cancel(true);
		}
		if (current == null) {
			boolean close;
			synchronized (lifecycleLock) {
				close = !workerActive;
			}
			if (close) {
				closeProviderSafely();
			}
			return;
		}
		current.shutdownNow();
		try {
			current.awaitTermination(stopWaitMillis, TimeUnit.MILLISECONDS);
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
		}
		if (current.isTerminated()) {
			closeProviderSafely();
		} else {
			LOGGER.debug("Thermal poll still finishing after stop wait; provider will close when it returns");
		}
	}

	private void closeProviderSafely() {
		synchronized (providerLock) {
			if (providerClosed) {
				return;
			}
			providerClosed = true;
			try {
				provider.close();
			} catch (Throwable throwable) {
				LOGGER.debug("Thermal provider close failed: {}", throwable.toString());
			}
		}
	}
}
