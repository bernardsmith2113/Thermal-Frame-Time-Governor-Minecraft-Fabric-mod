package dev.thermalgovernor.telemetry;

import java.util.concurrent.TimeUnit;

/**
 * Recent, fresh-only headroom history used to calculate the thermal trend.
 *
 * <p>Every sample is timestamped with a monotonic clock. Samples expire after
 * {@link #SAMPLE_MAX_AGE_NANOS}, so old measurements cannot keep influencing decisions. The
 * history is also cleared by the monitor whenever headroom or the provider becomes unavailable.
 * A trend stays {@link ThermalTrend#UNKNOWN} until at least three fresh samples exist.</p>
 *
 * <p>Android headroom rises towards 1.0 as throttling approaches, so rising headroom is
 * {@link ThermalTrend#WORSENING} and falling headroom is {@link ThermalTrend#IMPROVING}.</p>
 */
final class HeadroomTrend {
	static final int HISTORY_SIZE = 12;
	static final double TREND_THRESHOLD = 0.03;
	static final long SAMPLE_MAX_AGE_NANOS = TimeUnit.SECONDS.toNanos(30);

	private final double[] history = new double[HISTORY_SIZE];
	private final long[] timestamps = new long[HISTORY_SIZE];
	private int historyCount;
	private int historyIndex;

	void add(double headroom, long nowNanos) {
		synchronized (this) {
			pruneExpired(nowNanos);
			history[historyIndex] = headroom;
			timestamps[historyIndex] = nowNanos;
			historyIndex = (historyIndex + 1) % HISTORY_SIZE;
			if (historyCount < HISTORY_SIZE) {
				historyCount++;
			}
		}
	}

	void clear() {
		synchronized (this) {
			historyCount = 0;
			historyIndex = 0;
		}
	}

	ThermalTrend trend(long nowNanos) {
		synchronized (this) {
			pruneExpired(nowNanos);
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
	}

	private void pruneExpired(long nowNanos) {
		while (historyCount > 0) {
			int oldestIndex = (historyIndex - historyCount + HISTORY_SIZE) % HISTORY_SIZE;
			if (nowNanos - timestamps[oldestIndex] <= SAMPLE_MAX_AGE_NANOS) {
				break;
			}
			historyCount--;
		}
	}
}
