package dev.thermalgovernor.platform;

import java.util.Locale;

import dev.thermalgovernor.telemetry.ThermalProvider;
import dev.thermalgovernor.telemetry.android.AndroidThermalProvider;

/** Chooses the thermal provider for the current platform. */
public final class ThermalProviderFactory {
	private static final String[] ANDROID_FRAMEWORK_CLASSES = {
			"android.app.ActivityThread",
			"android.os.Build",
			"android.content.Context",
			"android.app.Application"
	};

	private ThermalProviderFactory() {
	}

	public static ThermalProvider create() {
		if (isAndroid()) {
			return new AndroidThermalProvider();
		}
		return new UnavailableThermalProvider("none (not Android)", describePlatform()
				+ ": Android thermal telemetry is not present, frame-time-only mode");
	}

	/**
	 * Detects Android without loading any Android classes eagerly.
	 *
	 * <p>Android JVM processes often report {@code os.name = Linux}, so system properties alone can
	 * miss them. A framework class presence check is added as a second signal. It only asks the
	 * class loader whether the class exists (no initialization), so desktop JVMs simply get
	 * {@code ClassNotFoundException} and stay non-Android.</p>
	 */
	public static boolean isAndroid() {
		String osName = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
		String vendor = System.getProperty("java.vm.vendor", "").toLowerCase(Locale.ROOT);
		String javaVendor = System.getProperty("java.vendor", "").toLowerCase(Locale.ROOT);
		if (osName.contains("android") || vendor.contains("android") || javaVendor.contains("android")
				|| System.getenv("ANDROID_ROOT") != null) {
			return true;
		}
		return hasAndroidFrameworkClass();
	}

	static boolean hasAndroidFrameworkClass() {
		ClassLoader loader = ThermalProviderFactory.class.getClassLoader();
		for (String className : ANDROID_FRAMEWORK_CLASSES) {
			try {
				Class.forName(className, false, loader);
				return true;
			} catch (ClassNotFoundException | LinkageError ignored) {
				// Try the next class, or fall through to false on a desktop JVM.
			} catch (Throwable ignored) {
				// Security or unusual class loaders must not break detection.
			}
		}
		return false;
	}

	public static String describePlatform() {
		return System.getProperty("os.name", "?") + " / " + System.getProperty("os.arch", "?")
				+ " / Java " + System.getProperty("java.version", "?");
	}
}
