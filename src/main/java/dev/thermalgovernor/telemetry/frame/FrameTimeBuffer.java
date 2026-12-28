package dev.thermalgovernor.telemetry.frame;

import java.util.Arrays;

/**
 * Bounded ring buffer of client-loop intervals in nanoseconds.
 *
 * <p>The buffer never grows and never allocates while intervals are recorded. The
 * scratch array used for percentile work is allocated once and reused.</p>
 *
 * <p>Not thread safe by design: it is only written on the render thread.</p>
 */
public final class FrameTimeBuffer {
	private final long[] samples;
	private final long[] scratch;
	private int writeIndex;
	private int size;
	private long totalRecorded;
	private long pauses;

	public FrameTimeBuffer(int capacity) {
		if (capacity < 8) {
			throw new IllegalArgumentException("capacity must be >= 8, got " + capacity);
		}
		this.samples = new long[capacity];
		this.scratch = new long[capacity];
	}

	public void add(long intervalNanos) {
		if (intervalNanos <= 0L) {
			return;
		}
		samples[writeIndex] = intervalNanos;
		writeIndex = (writeIndex + 1) % samples.length;
		if (size < samples.length) {
			size++;
		}
		totalRecorded++;
	}

	/** Records a long interruption (pause, loading, alt-tab) without treating it as a frame. */
	public void addPause() {
		pauses++;
	}

	public void clear() {
		writeIndex = 0;
		size = 0;
		totalRecorded = 0;
		pauses = 0;
		Arrays.fill(samples, 0L);
	}

	public int size() {
		return size;
	}

	public int capacity() {
		return samples.length;
	}

	public long totalRecorded() {
		return totalRecorded;
	}

	public long pauses() {
		return pauses;
	}

	public long lastIntervalNanos() {
		if (size == 0) {
			return 0L;
		}
		int last = (writeIndex - 1 + samples.length) % samples.length;
		return samples[last];
	}

	/**
	 * Computes statistics for the newest {@code windowFrames} intervals (at most the
	 * buffer capacity).
	 *
	 * @param windowFrames how many of the newest intervals to analyse
	 * @param targetNanos  configured target interval, used to classify spikes
	 * @param spikeFactor  an interval counts as a spike above {@code targetNanos * spikeFactor}
	 * @param nowNanos     monotonic time of this computation, stored in the result
	 */
	public FrameTimeStats stats(int windowFrames, double targetNanos, double spikeFactor, long nowNanos) {
		int count = Math.min(size, Math.max(1, Math.min(windowFrames, samples.length)));
		if (count == 0) {
			return FrameTimeStats.EMPTY;
		}

		long sum = 0L;
		long worst = 0L;
		int spikes = 0;
		double spikeLimit = targetNanos * spikeFactor;
		for (int i = 0; i < count; i++) {
			long value = samples[(writeIndex - 1 - i + samples.length * 2) % samples.length];
			scratch[i] = value;
			sum += value;
			if (value > worst) {
				worst = value;
			}
			if (spikeLimit > 0.0 && value > spikeLimit) {
				spikes++;
			}
		}

		double mean = (double) sum / count;
		double varianceSum = 0.0;
		for (int i = 0; i < count; i++) {
			double diff = scratch[i] - mean;
			varianceSum += diff * diff;
		}
		double stdDev = Math.sqrt(varianceSum / count);

		// Slowest one percent of intervals; at least one sample.
		int slowCount = Math.max(1, count / 100);
		Arrays.sort(scratch, 0, count);
		long slowSum = 0L;
		for (int i = count - slowCount; i < count; i++) {
			slowSum += scratch[i];
		}
		double onePercentLowNanos = (double) slowSum / slowCount;

		double stability = mean > 0.0 ? 100.0 * (1.0 - (stdDev / mean)) : 100.0;
		double avgMillis = mean / 1_000_000.0;

		return new FrameTimeStats(
				count,
				avgMillis,
				worst / 1_000_000.0,
				onePercentLowNanos / 1_000_000.0,
				stdDev / 1_000_000.0,
				stability,
				spikes,
				avgMillis > 0.0 ? 1000.0 / avgMillis : 0.0,
				lastIntervalNanos() / 1_000_000.0,
				nowNanos
		);
	}
}
