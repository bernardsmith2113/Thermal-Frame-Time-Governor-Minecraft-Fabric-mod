package dev.thermalgovernor.telemetry;

/** Direction of recent, fresh thermal headroom samples. */
public enum ThermalTrend {
	/** Headroom rising towards 1.0: thermal pressure is increasing. */
	WORSENING,
	/** Headroom roughly constant. */
	STABLE,
	/** Headroom falling: the device is cooling. */
	IMPROVING,
	/** Not enough samples, or thermal data unavailable. */
	UNKNOWN
}
