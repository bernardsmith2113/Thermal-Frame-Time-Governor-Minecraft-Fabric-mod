package dev.thermalgovernor.telemetry;

/** Direction of thermal headroom over recent samples. */
public enum ThermalTrend {
	/** Headroom falling: thermal pressure is increasing. */
	WORSENING,
	/** Headroom roughly constant. */
	STABLE,
	/** Headroom rising: the device is cooling. */
	IMPROVING,
	/** Not enough samples, or thermal data unavailable. */
	UNKNOWN
}
