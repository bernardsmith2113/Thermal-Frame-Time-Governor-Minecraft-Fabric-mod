package dev.thermalgovernor.telemetry;

import java.util.ArrayDeque;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ThermalMonitorTest {

	private static final ThermalReading LIGHT = new ThermalReading(ThermalStatus.LIGHT, 0.4, 0.5, 1L);
	private static final ThermalReading MODERATE = new ThermalReading(ThermalStatus.MODERATE, 0.6, 0.7, 2L);

	private static void await(BooleanSupplier condition, long timeoutMillis) {
		long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
		while (System.nanoTime() < deadline) {
			if (condition.getAsBoolean()) {
				return;
			}
			try {
				Thread.sleep(5L);
			} catch (InterruptedException interrupted) {
				Thread.currentThread().interrupt();
				break;
			}
		}
		assertTrue(condition.getAsBoolean(), "condition not met within " + timeoutMillis + " ms");
	}

	private static final class ScriptedProvider implements ThermalProvider {
		final AtomicInteger openAttempts = new AtomicInteger();
		final AtomicInteger readCalls = new AtomicInteger();
		final AtomicInteger closeCalls = new AtomicInteger();
		volatile int openFailuresRemaining;
		volatile int failReadAtCall = -1;
		volatile ThermalReading reading = LIGHT;
		volatile ThermalReading readingAfterRecovery = MODERATE;
		volatile boolean usable;
		volatile String reason = "not opened";

		@Override
		public String name() {
			return "scripted";
		}

		@Override
		public boolean open() {
			openAttempts.incrementAndGet();
			if (openFailuresRemaining > 0) {
				openFailuresRemaining--;
				reason = "open failure";
				usable = false;
				return false;
			}
			usable = true;
			reason = null;
			return true;
		}

		@Override
		public boolean isUsable() {
			return usable;
		}

		@Override
		public String unavailableReason() {
			return reason;
		}

		@Override
		public ThermalReading read() {
			int call = readCalls.incrementAndGet();
			if (call == failReadAtCall) {
				usable = false;
				reason = "simulated read failure";
				return ThermalReading.UNAVAILABLE;
			}
			if (failReadAtCall > 0 && call > failReadAtCall) {
				return readingAfterRecovery;
			}
			return reading;
		}

		@Override
		public void close() {
			closeCalls.incrementAndGet();
			usable = false;
		}
	}

	@Test
	void retriesProviderOpenWithBackoffAfterStartupFailure() {
		ScriptedProvider provider = new ScriptedProvider();
		provider.openFailuresRemaining = 2;
		ThermalMonitor monitor = new ThermalMonitor(provider, 5L, 10L, 40L, 200L);
		try {
			monitor.start();
			await(() -> monitor.snapshot().available(), 3000L);
			assertTrue(provider.openAttempts.get() >= 3, "monitor must reopen after startup failures");
			assertEquals(ThermalStatus.LIGHT, monitor.snapshot().status());
		} finally {
			monitor.stop();
		}
	}

	@Test
	void readFailureMakesProviderReopenAndRecover() {
		ScriptedProvider provider = new ScriptedProvider();
		provider.failReadAtCall = 2;
		ThermalMonitor monitor = new ThermalMonitor(provider, 5L, 10L, 40L, 200L);
		try {
			monitor.start();
			await(() -> monitor.snapshot().available(), 3000L);
			assertEquals(ThermalStatus.LIGHT, monitor.snapshot().status());
			await(() -> monitor.snapshot().available() && "scripted".equals(monitor.snapshot().providerName())
					&& provider.readCalls.get() >= 3 && monitor.snapshot().status() == ThermalStatus.MODERATE, 3000L);
			assertTrue(provider.openAttempts.get() >= 2, "provider must be reopened after a read failure");
		} finally {
			monitor.stop();
		}
	}

	@Test
	void disablingMonitoringStopsPollingAndReenableRestarts() {
		ScriptedProvider provider = new ScriptedProvider();
		ThermalMonitor monitor = new ThermalMonitor(provider, 5L, 10L, 40L, 200L);
		try {
			monitor.start();
			await(() -> monitor.snapshot().available(), 3000L);
			monitor.setEnabled(false);
			assertFalse(monitor.snapshot().available());
			assertTrue(monitor.snapshot().unavailableReason().contains("disabled"));
			Thread.sleep(30L);
			int callsWhileDisabled = provider.readCalls.get();
			Thread.sleep(40L);
			assertEquals(callsWhileDisabled, provider.readCalls.get(), "disabled monitor must not keep reading");

			monitor.setEnabled(true);
			await(() -> monitor.snapshot().available() && provider.readCalls.get() > callsWhileDisabled, 3000L);
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
		} finally {
			monitor.stop();
		}
	}

	private static final class ControlledProvider implements ThermalProvider {
		final AtomicInteger openAttempts = new AtomicInteger();
		final AtomicInteger readCalls = new AtomicInteger();
		private final ArrayDeque<ThermalReading> pending = new ArrayDeque<>();
		private volatile boolean usable;
		private volatile String reason = "not opened";
		private volatile ThermalReading hold = LIGHT;
		private volatile boolean failNextRead;

		synchronized void enqueue(double... headrooms) {
			for (double headroom : headrooms) {
				pending.add(new ThermalReading(ThermalStatus.LIGHT, headroom, headroom + 0.05, 1L));
			}
		}

		synchronized void setHold(ThermalReading reading) {
			hold = reading;
		}

		void failNextRead() {
			failNextRead = true;
		}

		@Override
		public String name() {
			return "controlled";
		}

		@Override
		public synchronized boolean open() {
			openAttempts.incrementAndGet();
			usable = true;
			reason = null;
			return true;
		}

		@Override
		public boolean isUsable() {
			return usable;
		}

		@Override
		public String unavailableReason() {
			return reason;
		}

		@Override
		public ThermalReading read() {
			readCalls.incrementAndGet();
			if (failNextRead) {
				failNextRead = false;
				usable = false;
				reason = "simulated read failure";
				return ThermalReading.UNAVAILABLE;
			}
			ThermalReading next;
			synchronized (this) {
				next = pending.poll();
				if (next == null) {
					next = hold;
				}
			}
			return next;
		}

		@Override
		public void close() {
			usable = false;
		}
	}

	private static final ThermalReading STATUS_ONLY_MODERATE =
			new ThermalReading(ThermalStatus.MODERATE, Double.NaN, Double.NaN, 1L);

	@Test
	void statusOnlyModeClearsOldWorseningTrendAndKeepsStatus() {
		ControlledProvider provider = new ControlledProvider();
		provider.enqueue(0.40, 0.50, 0.65, 0.70);
		provider.setHold(new ThermalReading(ThermalStatus.LIGHT, 0.70, 0.75, 1L));
		ThermalMonitor monitor = new ThermalMonitor(provider, 5L, 10L, 40L, 200L);
		try {
			monitor.start();
			await(() -> monitor.snapshot().available()
					&& monitor.snapshot().trend() == ThermalTrend.WORSENING, 3000L);

			provider.setHold(STATUS_ONLY_MODERATE);
			await(() -> monitor.snapshot().available() && monitor.snapshot().isPartial()
					&& monitor.snapshot().status() == ThermalStatus.MODERATE
					&& monitor.snapshot().trend() == ThermalTrend.UNKNOWN, 3000L);
			assertTrue(monitor.snapshot().available(), "status-only telemetry remains available");
			assertEquals(ThermalStatus.MODERATE, monitor.snapshot().status());
			assertEquals(ThermalTrend.UNKNOWN, monitor.snapshot().trend());
		} finally {
			monitor.stop();
		}
	}

	@Test
	void providerFailureClearsHistoryAndReopenNeedsFreshSamples() {
		ControlledProvider provider = new ControlledProvider();
		provider.enqueue(0.40, 0.50, 0.65, 0.70);
		provider.setHold(new ThermalReading(ThermalStatus.LIGHT, 0.70, 0.75, 1L));
		ThermalMonitor monitor = new ThermalMonitor(provider, 5L, 300L, 1200L, 200L);
		try {
			monitor.start();
			await(() -> monitor.snapshot().available()
					&& monitor.snapshot().trend() == ThermalTrend.WORSENING, 3000L);

			provider.failNextRead();
			await(() -> !monitor.snapshot().available()
					&& monitor.snapshot().trend() == ThermalTrend.UNKNOWN, 3000L);

			provider.setHold(STATUS_ONLY_MODERATE);
			await(() -> monitor.snapshot().available() && monitor.snapshot().isPartial()
					&& provider.openAttempts.get() >= 2
					&& monitor.snapshot().trend() == ThermalTrend.UNKNOWN, 3000L);
			assertEquals(ThermalTrend.UNKNOWN, monitor.snapshot().trend(),
					"reopening must not immediately reuse pre-failure history");

			provider.enqueue(0.80, 0.90);
			provider.setHold(new ThermalReading(ThermalStatus.MODERATE, 0.98, 1.0, 1L));
			await(() -> monitor.snapshot().hasHeadroom()
					&& monitor.snapshot().trend() == ThermalTrend.WORSENING, 3000L);
		} finally {
			monitor.stop();
		}
	}

	@Test
	void disablingAndReenablingMonitoringResetsHeadroomHistory() {
		ControlledProvider provider = new ControlledProvider();
		provider.enqueue(0.40, 0.50, 0.65, 0.70);
		provider.setHold(new ThermalReading(ThermalStatus.LIGHT, 0.70, 0.75, 1L));
		ThermalMonitor monitor = new ThermalMonitor(provider, 5L, 10L, 40L, 200L);
		try {
			monitor.start();
			await(() -> monitor.snapshot().available()
					&& monitor.snapshot().trend() == ThermalTrend.WORSENING, 3000L);

			monitor.setEnabled(false);
			assertFalse(monitor.snapshot().available());
			assertEquals(ThermalTrend.UNKNOWN, monitor.snapshot().trend());

			provider.setHold(STATUS_ONLY_MODERATE);
			monitor.setEnabled(true);
			await(() -> monitor.snapshot().available() && monitor.snapshot().isPartial()
					&& monitor.snapshot().trend() == ThermalTrend.UNKNOWN, 3000L);
			assertEquals(ThermalTrend.UNKNOWN, monitor.snapshot().trend(),
					"old trend must not return after monitoring is re-enabled");

			provider.enqueue(0.70, 0.80);
			provider.setHold(new ThermalReading(ThermalStatus.MODERATE, 0.90, 0.95, 1L));
			await(() -> monitor.snapshot().hasHeadroom()
					&& monitor.snapshot().trend() == ThermalTrend.WORSENING, 3000L);
		} finally {
			monitor.stop();
		}
	}

	private static final class BlockingProvider implements ThermalProvider {
		final CountDownLatch readStarted = new CountDownLatch(1);
		final CountDownLatch releaseRead = new CountDownLatch(1);
		final AtomicInteger closeCalls = new AtomicInteger();
		volatile boolean usable;

		@Override
		public String name() {
			return "blocking";
		}

		@Override
		public boolean open() {
			usable = true;
			return true;
		}

		@Override
		public boolean isUsable() {
			return usable;
		}

		@Override
		public String unavailableReason() {
			return null;
		}

		@Override
		public ThermalReading read() {
			readStarted.countDown();
			boolean released = false;
			while (!released) {
				try {
					released = releaseRead.await(100L, TimeUnit.MILLISECONDS);
				} catch (InterruptedException ignored) {
					// Simulate a native call that does not react to interruption.
				}
			}
			return LIGHT;
		}

		@Override
		public void close() {
			closeCalls.incrementAndGet();
			usable = false;
		}
	}

	@Test
	void shutdownDoesNotCloseProviderWhileNativeCallIsRunning() {
		BlockingProvider provider = new BlockingProvider();
		ThermalMonitor monitor = new ThermalMonitor(provider, 5L, 10L, 40L, 50L);
		monitor.start();
		try {
			assertTrue(provider.readStarted.await(2, TimeUnit.SECONDS), "poll read must start");
			monitor.stop();
			assertEquals(0, provider.closeCalls.get(),
					"stop must not free provider resources while a native read is still running");
			provider.releaseRead.countDown();
			await(() -> provider.closeCalls.get() == 1, 2000L);
			monitor.stop();
			assertEquals(1, provider.closeCalls.get(), "stop must be idempotent");
			assertFalse(monitor.isRunning());
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
		} finally {
			provider.releaseRead.countDown();
		}
	}
}
