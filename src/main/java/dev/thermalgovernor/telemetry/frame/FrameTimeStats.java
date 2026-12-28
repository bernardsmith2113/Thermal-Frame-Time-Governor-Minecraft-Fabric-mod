package dev.thermalgovernor.telemetry.frame;

/**
 * Immutable statistics about a window of client-loop intervals.
 *
 * <p>All values are measured from the interval between two calls of
 * {@code MinecraftClient.render}. That interval includes the time the client waits on
 * a frame-rate limit or on VSync, so it is NOT GPU execution time and NOT the time the
 * display presents a frame.</p>
 */
public record FrameTimeStats(
		int sampleCount,
		double averageMillis,
		double worstMillis,
		double onePercentLowMillis,
		double standardDeviationMillis,
		double stabilityPercent,
		int spikes,
		double effectiveFps,
		double lastIntervalMillis,
		long capturedAtNanos
) {
	public static final FrameTimeStats EMPTY = new FrameTimeStats(0, 0.0, 0.0, 0.0, 0.0, 100.0, 0, 0.0, 0.0, 0L);

	public FrameTimeStats {
		averageMillis = sanitize(averageMillis);
		worstMillis = sanitize(worstMillis);
		onePercentLowMillis = sanitize(onePercentLowMillis);
		standardDeviationMillis = sanitize(standardDeviationMillis);
		stabilityPercent = Math.max(0.0, Math.min(100.0, sanitize(stabilityPercent)));
		effectiveFps = sanitize(effectiveFps);
		lastIntervalMillis = sanitize(lastIntervalMillis);
	}

	public boolean hasSamples() {
		return sampleCount > 0;
	}

	/**
	 * One percent low as a frame rate, computed from the slowest one percent of intervals.
	 */
	public double onePercentLowFps() {
		return onePercentLowMillis > 0.0 ? 1000.0 / onePercentLowMillis : 0.0;
	}

	public static double sanitize(double value) {
		if (Double.isNaN(value) || Double.isInfinite(value)) {
			return 0.0;
		}
		return value;
	}
}
