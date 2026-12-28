package dev.thermalgovernor.telemetry;

/**
 * Source of Android thermal data.
 *
 * <p>Providers are opened and read from the {@link ThermalMonitor} polling thread only, so
 * implementations do not need to be re-entrant.</p>
 */
public interface ThermalProvider extends AutoCloseable {
	/** Human readable provider name, shown in the GUI and the HUD. */
	String name();

	/**
	 * Prepares the provider.
	 *
	 * @return {@code true} when readings are possible, {@code false} otherwise
	 */
	boolean open();

	boolean isUsable();

	/** Why the provider is not usable, or {@code null} when it is. */
	String unavailableReason();

	/** Reads the current values. Never blocks for long; called off the render thread. */
	ThermalReading read();

	@Override
	void close();
}
