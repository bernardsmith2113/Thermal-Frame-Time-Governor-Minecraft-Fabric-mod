package dev.thermalgovernor.telemetry;

import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HeadroomTrendTest {

	private static long seconds(double seconds) {
		return (long) (seconds * TimeUnit.SECONDS.toNanos(1));
	}

	@Test
	void freshRisingHeadroomProducesWorseningTrend() {
		HeadroomTrend trend = new HeadroomTrend();
		// Android headroom rises towards 1.0 as throttling approaches.
		trend.add(0.40, seconds(0));
		trend.add(0.50, seconds(1));
		trend.add(0.65, seconds(2));
		assertEquals(ThermalTrend.WORSENING, trend.trend(seconds(3)));
	}

	@Test
	void freshFallingHeadroomProducesImprovingTrend() {
		HeadroomTrend trend = new HeadroomTrend();
		trend.add(0.70, seconds(0));
		trend.add(0.55, seconds(1));
		trend.add(0.40, seconds(2));
		assertEquals(ThermalTrend.IMPROVING, trend.trend(seconds(3)));
	}

	@Test
	void missingOrInsufficientHeadroomProducesUnknownTrend() {
		HeadroomTrend trend = new HeadroomTrend();
		assertEquals(ThermalTrend.UNKNOWN, trend.trend(seconds(0)));
		trend.add(0.40, seconds(0));
		trend.add(0.50, seconds(1));
		assertEquals(ThermalTrend.UNKNOWN, trend.trend(seconds(2)), "two samples are not enough");
		trend.clear();
		assertEquals(ThermalTrend.UNKNOWN, trend.trend(seconds(3)), "cleared history is unknown");
	}

	@Test
	void freshSamplesAreRequiredAgainAfterClear() {
		HeadroomTrend trend = new HeadroomTrend();
		trend.add(0.40, seconds(0));
		trend.add(0.50, seconds(1));
		trend.add(0.65, seconds(2));
		assertEquals(ThermalTrend.WORSENING, trend.trend(seconds(3)));

		trend.clear();
		assertEquals(ThermalTrend.UNKNOWN, trend.trend(seconds(4)));
		trend.add(0.90, seconds(5));
		assertEquals(ThermalTrend.UNKNOWN, trend.trend(seconds(6)), "one new sample is not enough");
		trend.add(0.95, seconds(7));
		assertEquals(ThermalTrend.UNKNOWN, trend.trend(seconds(8)), "two new samples are not enough");
		trend.add(0.99, seconds(9));
		assertEquals(ThermalTrend.WORSENING, trend.trend(seconds(10)), "three fresh samples restore the trend");
	}

	@Test
	void staleSamplesExpireAndCannotKeepTrending() {
		HeadroomTrend trend = new HeadroomTrend();
		trend.add(0.40, seconds(0));
		trend.add(0.50, seconds(1));
		trend.add(0.65, seconds(2));
		assertEquals(ThermalTrend.WORSENING, trend.trend(seconds(3)));

		long expired = seconds(2) + HeadroomTrend.SAMPLE_MAX_AGE_NANOS + seconds(1);
		assertEquals(ThermalTrend.UNKNOWN, trend.trend(expired), "old samples must expire");

		trend.add(0.30, expired);
		trend.add(0.20, expired + seconds(1));
		trend.add(0.10, expired + seconds(2));
		assertEquals(ThermalTrend.IMPROVING, trend.trend(expired + seconds(3)),
				"only fresh samples influence the new trend");
	}
}
