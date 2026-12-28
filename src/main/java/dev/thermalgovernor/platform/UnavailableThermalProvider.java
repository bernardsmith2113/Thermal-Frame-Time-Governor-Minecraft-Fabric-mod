package dev.thermalgovernor.platform;

import dev.thermalgovernor.telemetry.ThermalProvider;
import dev.thermalgovernor.telemetry.ThermalReading;

/** Provider that is always unavailable; used on platforms without Android thermal data. */
public final class UnavailableThermalProvider implements ThermalProvider {
	private final String providerName;
	private final String reason;

	public UnavailableThermalProvider(String providerName, String reason) {
		this.providerName = providerName;
		this.reason = reason;
	}

	@Override
	public String name() {
		return providerName;
	}

	@Override
	public boolean open() {
		return false;
	}

	@Override
	public boolean isUsable() {
		return false;
	}

	@Override
	public String unavailableReason() {
		return reason;
	}

	@Override
	public ThermalReading read() {
		return ThermalReading.UNAVAILABLE;
	}

	@Override
	public void close() {
	}
}
