package dev.thermalgovernor.telemetry;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ThermalReadingTest {

	@Test
	void androidStatusValuesMapExactly() {
		assertEquals(ThermalStatus.NONE, ThermalStatus.fromAndroidValue(0));
		assertEquals(ThermalStatus.LIGHT, ThermalStatus.fromAndroidValue(1));
		assertEquals(ThermalStatus.MODERATE, ThermalStatus.fromAndroidValue(2));
		assertEquals(ThermalStatus.SEVERE, ThermalStatus.fromAndroidValue(3));
		assertEquals(ThermalStatus.CRITICAL, ThermalStatus.fromAndroidValue(4));
		assertEquals(ThermalStatus.EMERGENCY, ThermalStatus.fromAndroidValue(5));
		assertEquals(ThermalStatus.SHUTDOWN, ThermalStatus.fromAndroidValue(6));
		assertEquals(ThermalStatus.NONE, ThermalStatus.fromAndroidValue(42));
		assertEquals(7, ThermalStatus.values().length, "no invented statuses");
	}

	@Test
	void nanHeadroomIsUnavailable() {
		assertTrue(Double.isNaN(ThermalReading.sanitizeHeadroom(Double.NaN)));
		assertTrue(Double.isNaN(ThermalReading.sanitizeHeadroom(Double.POSITIVE_INFINITY)));
		assertTrue(Double.isNaN(ThermalReading.sanitizeHeadroom(-0.5)));
		assertEquals(0.87, ThermalReading.sanitizeHeadroom(0.87), 0.0001);
	}

	@Test
	void readingAvailabilityFollowsStatusOnly() {
		ThermalReading reading = new ThermalReading(ThermalStatus.LIGHT, Double.NaN, Double.NaN, 1L);
		assertTrue(reading.isAvailable());
		assertFalse(reading.hasCurrentHeadroom());
		assertFalse(reading.hasForecast());
	}

	@Test
	void unavailableReadingIsNotAvailable() {
		assertFalse(ThermalReading.UNAVAILABLE.isAvailable());
	}

	@Test
	void unavailableSnapshotExplainsItself() {
		ThermalSnapshot snapshot = ThermalSnapshot.unavailable("test", "no libffi");
		assertFalse(snapshot.available());
		assertEquals("no libffi", snapshot.unavailableReason());
		assertTrue(snapshot.trend() == ThermalTrend.UNKNOWN);
	}
}
