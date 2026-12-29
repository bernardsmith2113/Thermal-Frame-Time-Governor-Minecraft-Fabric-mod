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
 *   <li>{@code AThermal_getThermalHeadroom(manager, forecastSeconds)} (optional)</li>
 * </ul>
 *
 * <p>{@code AThermal_getCurrentThermalStatus} exists since Android 11 (API 30) and
 * {@code AThermal_getThermalHeadroom} since Android 12 (API 31). The bindings are resolved at
 * runtime. When the headroom symbol is missing, the provider stays usable in status-only mode
 * instead of disabling thermal monitoring. An older device without the status API yields
 * "not available" instead of a crash.</p>
 *
 * <p>No root, no private framework calls and no sysfs reads are used.</p>
 */
public final class AndroidThermalProvider implements ThermalProvider {
	private static final Logger LOGGER = LoggerFactory.getLogger("thermal-frame-governor/android");

	private SharedLibrary androidLibrary;
	private LibFfiBridge ffi;
	private long acquireManager;
	private long releaseManager;
	private long getCurrentStatus;
	private long getThermalHeadroom;
	private long manager;
	private volatile boolean usable;
	private volatile boolean headroomAvailable;
	private volatile String unavailableReason = "not opened";

	@Override
	public String name() {
		if (usable && !headroomAvailable) {
			return "Android NDK thermal (libandroid.so, status only)";
		}
		return "Android NDK thermal (libandroid.so)";
	}

	@Override
	public synchronized boolean open() {
		if (usable) {
			return true;
		}
		releaseAndClose();
		unavailableReason = "not opened";
		usable = false;
		headroomAvailable = false;

		if (!LibFfiBridge.isSupported()) {
			unavailableReason = LibFfiBridge.unsupportedReason();
			return false;
		}

		try {
			ffi = LibFfiBridge.create();
		} catch (Throwable throwable) {
			unavailableReason = "libffi initialisation failed: " + throwable.getMessage();
			releaseAndClose();
			return false;
		}

		try {
			androidLibrary = Library.loadNative("android", "libandroid.so");
		} catch (Throwable throwable) {
			unavailableReason = "could not load libandroid.so: " + throwable.getClass().getSimpleName();
			releaseAndClose();
			return false;
		}

		if (androidLibrary == null) {
			unavailableReason = "libandroid.so not reachable from this launcher";
			releaseAndClose();
			return false;
		}

		acquireManager = androidLibrary.getFunctionAddress("AThermal_acquireManager");
		releaseManager = androidLibrary.getFunctionAddress("AThermal_releaseManager");
		getCurrentStatus = androidLibrary.getFunctionAddress("AThermal_getCurrentThermalStatus");
		getThermalHeadroom = androidLibrary.getFunctionAddress("AThermal_getThermalHeadroom");

		if (acquireManager == 0L || releaseManager == 0L || getCurrentStatus == 0L) {
			unavailableReason = "Android thermal status symbols are missing (needs Android 11 / API 30 or newer)";
			releaseAndClose();
			return false;
		}

		try {
			manager = ffi.callPointer(acquireManager);
		} catch (Throwable throwable) {
			unavailableReason = "AThermal_acquireManager failed: " + throwable.getMessage();
			releaseAndClose();
			return false;
		}

		if (manager == 0L) {
			unavailableReason = "AThermal_acquireManager returned no manager";
			releaseAndClose();
			return false;
		}

		headroomAvailable = getThermalHeadroom != 0L;
		usable = true;
		unavailableReason = null;
		LOGGER.info("Android thermal manager acquired (headroom {})", headroomAvailable ? "available" : "not available, status-only mode");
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
	public synchronized ThermalReading read() {
		if (!usable || manager == 0L || ffi == null) {
			return ThermalReading.UNAVAILABLE;
		}
		long now = System.currentTimeMillis();
		try {
			int statusValue = ffi.callInt32(getCurrentStatus, manager);
			ThermalStatus status = ThermalStatus.fromAndroidValue(statusValue);
			if (status == null) {
				String reason = ThermalStatus.isAndroidError(statusValue)
						? "Android thermal status returned ATHERMAL_STATUS_ERROR"
						: "Android thermal status returned unknown value " + statusValue;
				markUnusable(reason);
				return ThermalReading.UNAVAILABLE;
			}

			double current = Double.NaN;
			double forecast = Double.NaN;
			if (headroomAvailable) {
				try {
					current = ffi.callFloat(getThermalHeadroom, manager, 0);
					forecast = ffi.callFloat(getThermalHeadroom, manager, 10);
				} catch (Throwable throwable) {
					// Keep status monitoring; optional headroom failing must not disable status.
					headroomAvailable = false;
					LOGGER.warn("Android thermal headroom call failed, continuing status-only: {}", throwable.toString());
				}
			}
			return new ThermalReading(status, current, forecast, now);
		} catch (Throwable throwable) {
			markUnusable("read failed: " + throwable.getClass().getSimpleName());
			LOGGER.warn("Android thermal read failed: {}", throwable.toString());
			return ThermalReading.UNAVAILABLE;
		}
	}

	private void markUnusable(String reason) {
		usable = false;
		unavailableReason = reason;
		releaseAndClose();
	}

	@Override
	public synchronized void close() {
		usable = false;
		releaseAndClose();
	}

	/** Releases the native manager, libffi call interfaces and library handle. Idempotent. */
	private void releaseAndClose() {
		if (manager != 0L && releaseManager != 0L && ffi != null) {
			try {
				ffi.callVoidWithPointer(releaseManager, manager);
			} catch (Throwable throwable) {
				LOGGER.debug("AThermal_releaseManager failed: {}", throwable.toString());
			}
		}
		manager = 0L;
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
		acquireManager = 0L;
		releaseManager = 0L;
		getCurrentStatus = 0L;
		getThermalHeadroom = 0L;
		headroomAvailable = false;
	}
}
