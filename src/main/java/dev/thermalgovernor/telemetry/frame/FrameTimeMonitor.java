package dev.thermalgovernor.telemetry.frame;

/**
 * Frame-time monitor.
 *
 * <p>{@link #onFrame(long)} is called once per rendered frame from the client render hook and
 * stays cheap: one subtraction, one ring-buffer write, and stats only every
 * {@link #STATS_INTERVAL_NANOS}.</p>
 */
public final class FrameTimeMonitor {
	private static final long STATS_INTERVAL_NANOS = 250_000_000L;

	private final FrameTimeBuffer buffer;
	private long lastFrameNanos;
	private long lastStatsNanos;
	private long lastTickNanos;
	private volatile FrameTimeStats stats = FrameTimeStats.EMPTY;
	private volatile long pauseNanos = 1_500_000_000L;
	private volatile int windowFrames = 240;
	private volatile double targetNanos = 1_000_000_000.0 / 90.0;
	private volatile double spikeFactor = 1.8;
	private volatile boolean running = true;
	private long frameCount;

	public FrameTimeMonitor(int capacity) {
		this.buffer = new FrameTimeBuffer(capacity);
	}

	/** Called once per client frame from the render hook. */
	public void onFrame(long nowNanos) {
		long previous = lastFrameNanos;
		lastFrameNanos = nowNanos;
		if (!running || previous == 0L) {
			return;
		}
		long delta = nowNanos - previous;
		if (delta <= 0L) {
			return;
		}
		frameCount++;
		if (delta > pauseNanos) {
			// A pause, world load or launcher stall: not a useful frame interval.
			buffer.addPause();
		} else {
			buffer.add(delta);
		}
		if (nowNanos - lastStatsNanos >= STATS_INTERVAL_NANOS) {
			lastStatsNanos = nowNanos;
			stats = buffer.stats(windowFrames, targetNanos, spikeFactor, nowNanos);
		}
	}

	/** Called once per client tick; marks that the client loop is alive. */
	public void onTick(long nowNanos) {
		lastTickNanos = nowNanos;
	}

	public long lastTickNanos() {
		return lastTickNanos;
	}

	public long frameCount() {
		return frameCount;
	}

	public FrameTimeStats stats() {
		return stats;
	}

	public FrameTimeBuffer buffer() {
		return buffer;
	}

	public long pauses() {
		return buffer.pauses();
	}

	public void setWindowFrames(int frames) {
		this.windowFrames = Math.max(30, Math.min(frames, buffer.capacity()));
	}

	public int windowFrames() {
		return windowFrames;
	}

	public void setTargetMillis(double targetMillis) {
		if (targetMillis > 0.0 && !Double.isNaN(targetMillis)) {
			this.targetNanos = targetMillis * 1_000_000.0;
		}
	}

	public void setSpikeFactor(double factor) {
		if (factor > 1.0) {
			this.spikeFactor = factor;
		}
	}

	public void setPauseThresholdMillis(long millis) {
		this.pauseNanos = Math.max(250L, millis) * 1_000_000L;
	}

	public void setRunning(boolean running) {
		this.running = running;
		if (!running) {
			reset();
		}
	}

	public boolean isRunning() {
		return running;
	}

	public void reset() {
		buffer.clear();
		lastFrameNanos = 0L;
		lastStatsNanos = 0L;
		stats = FrameTimeStats.EMPTY;
	}
}
