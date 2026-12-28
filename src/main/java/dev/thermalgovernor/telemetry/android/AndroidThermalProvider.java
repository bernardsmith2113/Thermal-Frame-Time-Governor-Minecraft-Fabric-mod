package dev.thermalgovernor.telemetry.android;

import org.lwjgl.system.Library;
import org.lwjgl.system.SharedLibrary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.thermalgovernor.telemetry.ThermalProvider;
import dev.thermalgovernor.telemetry.ThermalReading;
import dev.thermalgovernor.telemetry.ThermalStatus;

/**
 * Android thermal provider built on the public NDK thermal API in {@code libandroid.so}:
 *
 * <ul>
 *   <li>{@code AThermal_acquireManager()} / {@code AThermal_releaseManager()}</li>
 *   <li>{@code AThermal_getCurrentThermalStatus()}</li>
 *   <li>{@code AThermal_getThermalHeadroom(manager, forecastSeconds)}</li>
 * </ul>
 *
 * <p>{@code AThermal_getCurrentThermalStatus} exists since Android 11 (API 30) and
 * {@code AThermal_getThermalHeadroom} since Android 12 (API 31). The bindings are resolved at
 * runtime, so an older device yields "not available" instead of a crash.</p>
 *
 * <p>No root, no private framework calls and no sysfs reads are used.</p>
 */
public final class AndroidThermalProvider implements ThermalProvider {
	private static final Logger LOGGER = LoggerFactory.getLogger("thermal-frame-governor/android");
	private static final String[] REQUIRED_SYMBOLS = {
			"AThermal_acquireManager",
			"AThermal_releaseManager",
			"AThermal_getCurrentThermalStatus",
			"AThermal_getThermalHeadroom"
	};

	private SharedLibrary androidLibrary;
	private LibFfiBridge ffi;
	private long acquireManager;
	private long releaseManager;
	private long getCurrentStatus;
	private long getThermalHeadroom;
	private long manager;
	private boolean usable;
	private String unavailableReason = "not opened";

	@Override
	public String name() {
		return "Android NDK thermal (libandroid.so)";
	}

	@Override
	public boolean open() {
		if (usable) {
			return true;
		}
		unavailableReason = "not opened";
		usable = false;

		if (!LibFfiBridge.isSupported()) {
			unavailableReason = LibFfiBridge.unsupportedReason();
			return false;
		}

		try {
			ffi = LibFfiBridge.create();
		} catch (Throwable throwable) {
			unavailableReason = "libffi initialisation failed: " + throwable.getMessage();
			closeQuietly();
			return false;
		}

		try {
			androidLibrary = Library.loadNative("android", "libandroid.so");
		} catch (Throwable throwable) {
			unavailableReason = "could not load libandroid.so: " + throwable.getClass().getSimpleName();
			closeQuietly();
			return false;
		}

		if (androidLibrary == null) {
			unavailableReason = "libandroid.so not reachable from this launcher";
			closeQuietly();
			return false;
		}

		acquireManager = androidLibrary.getFunctionAddress("AThermal_acquireManager");
		releaseManager = androidLibrary.getFunctionAddress("AThermal_releaseManager");
		getCurrentStatus = androidLibrary.getFunctionAddress("AThermal_getCurrentThermalStatus");
		getThermalHeadroom = androidLibrary.getFunctionAddress("AThermal_getThermalHeadroom");

		for (String symbol : REQUIRED_SYMBOLS) {
			long address = androidLibrary.getFunctionAddress(symbol);
			if (address == 0L) {
				unavailableReason = "Android thermal symbol missing: " + symbol
						+ " (needs Android 12 / API 31 or newer for headroom)";
				closeQuietly();
				return false;
			}
		}

		try {
			manager = ffi.callPointer(acquireManager);
		} catch (Throwable throwable) {
			unavailableReason = "AThermal_acquireManager failed: " + throwable.getMessage();
			closeQuietly();
			return false;
		}

		if (manager == 0L) {
			unavailableReason = "AThermal_acquireManager returned no manager";
			closeQuietly();
			return false;
		}

		usable = true;
		unavailableReason = null;
		LOGGER.info("Android thermal manager acquired");
		return true;
	}

	@Override
	public boolean isUsable() {
		return usable;
	}

	@Override
	public String unavailableReason() {
		return unavailableReason;
	}

	@Override
	public ThermalReading read() {
		if (!usable || manager == 0L) {
			return ThermalReading.UNAVAILABLE;
		}
		long now = System.currentTimeMillis();
		try {
			int statusValue = ffi.callInt32(getCurrentStatus, manager);
			double current = ffi.callFloat(getThermalHeadroom, manager, 0);
			double forecast = ffi.callFloat(getThermalHeadroom, manager, 10);
			return new ThermalReading(ThermalStatus.fromAndroidValue(statusValue), current, forecast, now);
		} catch (Throwable throwable) {
			usable = false;
			unavailableReason = "read failed: " + throwable.getClass().getSimpleName();
			LOGGER.warn("Android thermal read failed: {}", throwable.toString());
			return ThermalReading.UNAVAILABLE;
		}
	}

	@Override
	public void close() {
		if (manager != 0L && releaseManager != 0L && ffi != null) {
			try {
				ffi.callVoidWithPointer(releaseManager, manager);
			} catch (Throwable throwable) {
				LOGGER.debug("AThermal_releaseManager failed: {}", throwable.toString());
			}
		}
		manager = 0L;
		usable = false;
		closeQuietly();
	}

	private void closeQuietly() {
		if (ffi != null) {
			try {
				ffi.close();
			} catch (Throwable throwable) {
				LOGGER.debug("libffi close failed: {}", throwable.toString());
			}
			ffi = null;
		}
		if (androidLibrary != null) {
			try {
				androidLibrary.close();
			} catch (Throwable throwable) {
				LOGGER.debug("libandroid.so close failed: {}", throwable.toString());
			}
			androidLibrary = null;
		}
	}
}
