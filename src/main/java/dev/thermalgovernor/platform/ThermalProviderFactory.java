package dev.thermalgovernor.platform;

import java.util.Locale;

import dev.thermalgovernor.telemetry.ThermalProvider;
import dev.thermalgovernor.telemetry.android.AndroidThermalProvider;

/** Chooses the thermal provider for the current platform. */
public final class ThermalProviderFactory {
	private ThermalProviderFactory() {
	}

	public static ThermalProvider create() {
		if (isAndroid()) {
			return new AndroidThermalProvider();
		}
		return new UnavailableThermalProvider("none (not Android)", describePlatform()
				+ ": Android thermal telemetry is not present, frame-time-only mode");
	}

	public static boolean isAndroid() {
		String osName = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
		String vendor = System.getProperty("java.vm.vendor", "").toLowerCase(Locale.ROOT);
		return osName.contains("android") || vendor.contains("android") || System.getenv("ANDROID_ROOT") != null;
	}

	public static String describePlatform() {
		return System.getProperty("os.name", "?") + " / " + System.getProperty("os.arch", "?")
				+ " / Java " + System.getProperty("java.version", "?");
	}
}
