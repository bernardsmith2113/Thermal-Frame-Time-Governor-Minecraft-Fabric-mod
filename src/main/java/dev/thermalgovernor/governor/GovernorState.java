package dev.thermalgovernor.governor;

/** Operating state of the adaptive governor. */
public enum GovernorState {
	/** Device conditions are healthy. */
	NORMAL("Normal", 0),
	/** Thermal pressure or frame-time instability is rising. */
	WATCH("Watch", 1),
	/** Workload should be reduced now. */
	REDUCE("Reduce", 2),
	/** More substantial workload reduction is necessary. */
	HIGH_PRESSURE("High pressure", 3),
	/** Conditions improved and workload is being restored step by step. */
	RECOVERY("Recovery", 0);

	private final String displayName;
	private final int severity;

	GovernorState(String displayName, int severity) {
		this.displayName = displayName;
		this.severity = severity;
	}

	public String displayName() {
		return displayName;
	}

	/** Monotonic pressure ranking; RECOVERY ranks with NORMAL because it is a return path. */
	public int severity() {
		return severity;
	}
}
