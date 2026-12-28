package dev.thermalgovernor.telemetry.frame;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FrameTimeBufferTest {
	private static final long MILLIS = 1_000_000L;

	@Test
	void bufferRejectsTinyCapacity() {
		assertThrows(IllegalArgumentException.class, () -> new FrameTimeBuffer(4));
	}

	@Test
	void bufferIsBoundedAndKeepsNewestSamples() {
		FrameTimeBuffer buffer = new FrameTimeBuffer(8);
		for (int i = 1; i <= 20; i++) {
			buffer.add(i * MILLIS);
		}
		assertEquals(8, buffer.size());
		assertEquals(8, buffer.capacity());
		assertEquals(20 * MILLIS, buffer.lastIntervalNanos());

		FrameTimeStats stats = buffer.stats(8, 10 * MILLIS, 1.8, 1L);
		assertEquals(8, stats.sampleCount());
		assertEquals(16.5, stats.averageMillis(), 0.001);
		assertEquals(20.0, stats.worstMillis(), 0.001);
	}

	@Test
	void emptyBufferHasNoStats() {
		FrameTimeBuffer buffer = new FrameTimeBuffer(16);
		assertFalse(buffer.stats(16, 10 * MILLIS, 1.8, 1L).hasSamples());
		assertEquals(0L, buffer.lastIntervalNanos());
	}

	@Test
	void zeroAndNegativeIntervalsAreIgnored() {
		FrameTimeBuffer buffer = new FrameTimeBuffer(8);
		buffer.add(0L);
		buffer.add(-5L);
		assertEquals(0, buffer.size());
	}

	@Test
	void pausesAreCountedSeparately() {
		FrameTimeBuffer buffer = new FrameTimeBuffer(8);
		buffer.add(10 * MILLIS);
		buffer.addPause();
		assertEquals(1, buffer.size());
		assertEquals(1L, buffer.pauses());
	}

	@Test
	void onePercentLowUsesSlowestSamples() {
		FrameTimeBuffer buffer = new FrameTimeBuffer(200);
		for (int i = 0; i < 100; i++) {
			buffer.add(10 * MILLIS);
		}
		for (int i = 0; i < 100; i++) {
			buffer.add(50 * MILLIS);
		}
		FrameTimeStats stats = buffer.stats(200, 11 * MILLIS, 1.8, 1L);
		// Slowest 1% of 200 samples = 2 samples, both 50 ms.
		assertEquals(50.0, stats.onePercentLowMillis(), 0.001);
		assertEquals(20.0, stats.onePercentLowFps(), 0.01);
		assertTrue(stats.spikes() >= 100, "all slow samples are spikes above 1.8x target");
	}

	@Test
	void windowSmallerThanBufferUsesNewestSamples() {
		FrameTimeBuffer buffer = new FrameTimeBuffer(100);
		buffer.add(100 * MILLIS);
		for (int i = 0; i < 9; i++) {
			buffer.add(10 * MILLIS);
		}
		FrameTimeStats stats = buffer.stats(9, 10 * MILLIS, 1.8, 1L);
		assertEquals(9, stats.sampleCount());
		assertEquals(10.0, stats.averageMillis(), 0.001);
	}

	@Test
	void stabilityDropsWithJitter() {
		FrameTimeBuffer steady = new FrameTimeBuffer(60);
		FrameTimeBuffer jittery = new FrameTimeBuffer(60);
		for (int i = 0; i < 60; i++) {
			steady.add(10 * MILLIS);
			jittery.add((i % 2 == 0 ? 5 : 25) * MILLIS);
		}
		assertEquals(100.0, steady.stats(60, 10 * MILLIS, 1.8, 1L).stabilityPercent(), 0.001);
		assertTrue(jittery.stats(60, 10 * MILLIS, 1.8, 1L).stabilityPercent() < 60.0);
	}

	@Test
	void clearResetsEverything() {
		FrameTimeBuffer buffer = new FrameTimeBuffer(8);
		buffer.add(10 * MILLIS);
		buffer.addPause();
		buffer.clear();
		assertEquals(0, buffer.size());
		assertEquals(0L, buffer.pauses());
		assertEquals(0L, buffer.totalRecorded());
	}
}
