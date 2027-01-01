package dev.thermalgovernor.telemetry;

/**
 * Immutable, thread-safe view of the thermal telemetry used by the governor, the HUD and the GUI.
 */
public record ThermalSnapshot(
		boolean available,
		String providerName,
		String unavailableReason,
		ThermalStatus status,
		double currentHeadroom,
		double forecastHeadroom,
		ThermalTrend trend,
		long sampledAtMillis,
		long sequence
) {
	public static ThermalSnapshot unavailable(String providerName, String reason) {
		return new ThermalSnapshot(false, providerName, reason, null, Double.NaN, Double.NaN,
				ThermalTrend.UNKNOWN, System.currentTimeMillis(), 0L);
	}

	public boolean hasForecast() {
		return !Double.isNaN(forecastHeadroom) && !Double.isInfinite(forecastHeadroom);
	}

	public boolean hasHeadroom() {
		return !Double.isNaN(currentHeadroom) && !Double.isInfinite(currentHeadroom);
	}

	/** True when status is available but optional headroom/forecast telemetry is not. */
	public boolean isPartial() {
		return available && !hasHeadroom() && !hasForecast();
	}

	public double ageMillis() {
		return Math.max(0L, System.currentTimeMillis() - sampledAtMillis);
	}
}
