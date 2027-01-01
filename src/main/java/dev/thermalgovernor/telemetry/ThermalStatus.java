package dev.thermalgovernor.telemetry;

/**
 * Android thermal status values reported by {@code AThermal_getCurrentThermalStatus}.
 *
 * <p>The seven values below are the only valid values Android defines. Android also defines
 * {@code ATHERMAL_STATUS_ERROR = -1} for a failed query, and may return values from future
 * platform versions. Neither is a healthy status, so {@link #fromAndroidValue(int)} returns
 * {@code null} for them instead of inventing a status.</p>
 */
public enum ThermalStatus {
	NONE(0, 0.0),
	LIGHT(1, 0.35),
	MODERATE(2, 0.60),
	SEVERE(3, 0.85),
	CRITICAL(4, 1.00),
	EMERGENCY(5, 1.00),
	SHUTDOWN(6, 1.00);

	/** Documented Android error return value: {@code ATHERMAL_STATUS_ERROR = -1}. */
	public static final int ANDROID_ERROR = -1;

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

	/**
	 * Maps a raw Android status value to a status.
	 *
	 * @return the matching status, or {@code null} for the Android error value or any unknown value
	 */
	public static ThermalStatus fromAndroidValue(int value) {
		for (ThermalStatus status : values()) {
			if (status.androidValue == value) {
				return status;
			}
		}
		return null;
	}

	/** @return whether the raw value is the documented Android error return value */
	public static boolean isAndroidError(int value) {
		return value == ANDROID_ERROR;
	}
}
