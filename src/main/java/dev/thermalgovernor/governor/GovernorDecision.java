package dev.thermalgovernor.governor;

/**
 * Result of one engine evaluation.
 *
 * @param state          current operating state
 * @param controlLevel   workload reduction level to apply (0 = baseline settings, 4 = strongest)
 * @param advisoryLevel  level the engine would use if control were allowed
 * @param reason         short human readable explanation of the most recent decision
 * @param thermalPressure normalised thermal pressure, 0..1 (0 when thermal data is unavailable)
 * @param framePressure  normalised frame-time pressure, 0..1
 */
public record GovernorDecision(
		GovernorState state,
		int controlLevel,
		int advisoryLevel,
		String reason,
		double thermalPressure,
		double framePressure
) {
	public static final GovernorDecision IDLE = new GovernorDecision(GovernorState.NORMAL, 0, 0, "starting up", 0.0, 0.0);

	public GovernorDecision withLevel(int level) {
		return new GovernorDecision(state, level, advisoryLevel, reason, thermalPressure, framePressure);
	}
}
