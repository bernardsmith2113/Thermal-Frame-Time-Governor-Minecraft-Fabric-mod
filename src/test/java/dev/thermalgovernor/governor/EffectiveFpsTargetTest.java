package dev.thermalgovernor.governor;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EffectiveFpsTargetTest {

	@Test
	void sixtyFpsPlayerCapWithNinetyFpsTargetIsNotDegradation() {
		EffectiveFpsTarget target = EffectiveFpsTarget.compute(90, 60, false, 0);
		assertEquals(60, target.effectiveFps());
		assertEquals(1000.0 / 60.0, target.frameMillis(), 0.001);
		assertTrue(target.source().contains("player cap 60"));
	}

	@Test
	void ninetyFpsPlayerCapMatchesNinetyFpsTarget() {
		EffectiveFpsTarget target = EffectiveFpsTarget.compute(90, 90, false, 0);
		assertEquals(90, target.effectiveFps());
		assertEquals(1000.0 / 90.0, target.frameMillis(), 0.001);
	}

	@Test
	void unlimitedFpsUsesGovernorTarget() {
		EffectiveFpsTarget target = EffectiveFpsTarget.compute(90, EffectiveFpsTarget.UNLIMITED_CAP, false, 0);
		assertEquals(90, target.effectiveFps());
		assertEquals(1000.0 / 90.0, target.frameMillis(), 0.001);
	}

	@Test
	void zeroCapIsTreatedAsUnlimited() {
		EffectiveFpsTarget target = EffectiveFpsTarget.compute(120, 0, false, 0);
		assertEquals(120, target.effectiveFps());
	}

	@Test
	void vsyncWithKnownRefreshRateCapsTargetAtRefreshRate() {
		EffectiveFpsTarget target = EffectiveFpsTarget.compute(90, EffectiveFpsTarget.UNLIMITED_CAP, true, 60);
		assertEquals(60, target.effectiveFps());
		assertEquals(1000.0 / 60.0, target.frameMillis(), 0.001);
		assertTrue(target.source().contains("VSync 60 Hz"));
	}

	@Test
	void vsyncWithHigherRefreshRateKeepsGovernorTarget() {
		EffectiveFpsTarget target = EffectiveFpsTarget.compute(90, EffectiveFpsTarget.UNLIMITED_CAP, true, 120);
		assertEquals(90, target.effectiveFps());
		assertTrue(target.source().contains("VSync 120 Hz"));
	}

	@Test
	void unknownRefreshRateDoesNotGuessANumber() {
		EffectiveFpsTarget target = EffectiveFpsTarget.compute(90, 60, true, 0);
		assertEquals(60, target.effectiveFps());
		assertEquals(1000.0 / 60.0, target.frameMillis(), 0.001);
		assertTrue(target.source().contains("refresh rate unknown"));
	}
}
