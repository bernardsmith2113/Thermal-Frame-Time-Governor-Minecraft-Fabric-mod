package dev.thermalgovernor.telemetry;

/**
 * One thermal reading.
 *
 * <p>Thermal headroom is a normalised Android figure: {@code 1.0} means the device reached the
 * severe throttling threshold, values above 1.0 mean it already passed it. It is not a
 * temperature, not GPU or CPU usage, and it is not comparable between devices.
 * {@code Double.NaN} means "not available at this moment".</p>
 */
public record ThermalReading(ThermalStatus status, double currentHeadroom, double forecastHeadroom, long sampledAtMillis) {
	public static final ThermalReading UNAVAILABLE = new ThermalReading(null, Double.NaN, Double.NaN, 0L);

	public boolean isAvailable() {
		return status != null;
	}

	public boolean hasCurrentHeadroom() {
		return !Double.isNaN(currentHeadroom) && !Double.isInfinite(currentHeadroom);
	}

	public boolean hasForecast() {
		return !Double.isNaN(forecastHeadroom) && !Double.isInfinite(forecastHeadroom);
	}

	public static double sanitizeHeadroom(double value) {
		// Android returns NaN when it has no usable estimate yet.
		if (Double.isNaN(value) || Double.isInfinite(value) || value < 0.0) {
			return Double.NaN;
		}
		return value;
	}
}
