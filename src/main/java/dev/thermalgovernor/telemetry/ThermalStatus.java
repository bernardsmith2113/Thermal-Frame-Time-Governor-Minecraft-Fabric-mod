package dev.thermalgovernor.telemetry;

/**
 * Android thermal status values reported by {@code AThermal_getCurrentThermalStatus}.
 * These are the only values Android defines; no other status is invented here.
 */
public enum ThermalStatus {
	NONE(0, 0.0),
	LIGHT(1, 0.35),
	MODERATE(2, 0.60),
	SEVERE(3, 0.85),
	CRITICAL(4, 1.00),
	EMERGENCY(5, 1.00),
	SHUTDOWN(6, 1.00);

	private final int androidValue;
	private final double severity;

	ThermalStatus(int androidValue, double severity) {
		this.androidValue = androidValue;
		this.severity = severity;
	}

	public int androidValue() {
		return androidValue;
	}

	/** Normalised pressure 0.0 (none) to 1.0 (critical or worse). */
	public double severity() {
		return severity;
	}

	public static ThermalStatus fromAndroidValue(int value) {
		for (ThermalStatus status : values()) {
			if (status.androidValue == value) {
				return status;
			}
		}
		return NONE;
	}
}
