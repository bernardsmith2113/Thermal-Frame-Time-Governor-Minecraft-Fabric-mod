package dev.thermalgovernor.gui;

import org.junit.jupiter.api.Test;

import dev.thermalgovernor.telemetry.frame.FrameTimeStats;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Regression test for the v0.2.2 dashboard crash: the integer effective FPS target must use
 * an integer format specifier, while the measured frame-time values keep decimal formatting.
 */
class DashboardFormattingTest {

	private static FrameTimeStats stats() {
		return new FrameTimeStats(120, 16.67, 21.5, 19.25, 2.5, 92.5, 3, 59.95, 16.68, 0L);
	}

	@Test
	void fpsSummaryFormatsIntegerTargetAndDecimalMeasurements() {
		String line = GovernorScreen.formatFpsSummary(stats(), 120);
		assertEquals("FPS 60.0   interval 16.7 ms   avg 16.7 ms   target 120 FPS", line);
	}

	@Test
	void fpsSummaryFormatsOtherIntegerTargets() {
		String line = GovernorScreen.formatFpsSummary(FrameTimeStats.EMPTY, 90);
		assertEquals("FPS 0.0   interval 0.0 ms   avg 0.0 ms   target 90 FPS", line);
	}
}
