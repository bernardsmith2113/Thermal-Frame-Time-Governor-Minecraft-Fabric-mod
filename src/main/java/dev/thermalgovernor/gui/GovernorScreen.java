package dev.thermalgovernor.gui;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Supplier;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.client.gui.widget.SliderWidget;
import net.minecraft.text.Text;

import dev.thermalgovernor.ThermalFrameGovernor;
import dev.thermalgovernor.config.GovernorConfig;
import dev.thermalgovernor.governor.GovernorDecision;
import dev.thermalgovernor.governor.GovernorService;
import dev.thermalgovernor.platform.ThermalProviderFactory;
import dev.thermalgovernor.telemetry.ThermalSnapshot;
import dev.thermalgovernor.telemetry.frame.FrameTimeStats;

/**
 * The governor settings screen.
 *
 * <p>One screen serves every entry point: the title screen button, the vanilla video settings
 * button, VulkanMod's video settings screen and Mod Menu. It uses only the Minecraft GUI API, so
 * it works with the vanilla renderer and with VulkanMod, and every control is at least 20 pixels
 * tall for touch use.</p>
 */
public class GovernorScreen extends Screen {
	private static final int ROW_HEIGHT = 22;
	private static final int ROW_GAP = 2;

	public enum Tab {
		DASHBOARD("Dashboard"),
		GOVERNOR("Governor"),
		MONITORING("Monitoring"),
		HUD("HUD"),
		ABOUT("About");

		private final String label;

		Tab(String label) {
			this.label = label;
		}
	}

	private interface RowFactory {
		ClickableWidget create(int x, int y, int width);
	}

	private final Screen parent;
	private final Tab tab;
	private final int page;

	public GovernorScreen(Screen parent) {
		this(parent, Tab.DASHBOARD, 0);
	}

	public GovernorScreen(Screen parent, Tab tab, int page) {
		super(Text.literal("Thermal & Frame-Time Governor"));
		this.parent = parent;
		this.tab = tab;
		this.page = Math.max(0, page);
	}

	private static GovernorConfig config() {
		GovernorService service = GovernorService.get();
		return service != null ? service.config() : ThermalFrameGovernor.config();
	}

	@Override
	protected void init() {
		if (client == null) {
			return;
		}
		int tabCount = Tab.values().length;
		int available = width - 16;
		int tabWidth = Math.max(52, Math.min(110, available / tabCount - 2));
		int tabX = Math.max(4, (width - (tabWidth + 2) * tabCount + 2) / 2);
		for (Tab value : Tab.values()) {
			ButtonWidget button = ButtonWidget.builder(Text.literal(value.label), pressed -> switchTab(value, 0))
					.position(tabX, 24)
					.size(tabWidth, 20)
					.build();
			button.active = value != tab;
			addDrawableChild(button);
			tabX += tabWidth + 2;
		}

		List<RowFactory> rows = rowsFor(tab);
		int contentTop = 50;
		int contentBottom = height - 32;
		int pageSize = Math.max(1, (contentBottom - contentTop) / (ROW_HEIGHT + ROW_GAP));
		int pageCount = Math.max(1, (rows.size() + pageSize - 1) / pageSize);
		int currentPage = Math.min(page, pageCount - 1);

		int rowWidth = Math.min(320, width - 16);
		int x = (width - rowWidth) / 2;
		int y = contentTop;
		int from = currentPage * pageSize;
		int to = Math.min(rows.size(), from + pageSize);
		for (int i = from; i < to; i++) {
			ClickableWidget widget = rows.get(i).create(x, y, rowWidth);
			if (widget != null) {
				addDrawableChild(widget);
			}
			y += ROW_HEIGHT + ROW_GAP;
		}

		if (pageCount > 1) {
			int navY = height - 28;
			ButtonWidget previous = ButtonWidget.builder(Text.literal("< Page " + (currentPage + 1) + "/" + pageCount),
					pressed -> switchTab(tab, Math.max(0, currentPage - 1)))
					.position(4, navY)
					.size(110, 20)
					.build();
			previous.active = currentPage > 0;
			addDrawableChild(previous);

			ButtonWidget next = ButtonWidget.builder(Text.literal("Next >"),
					pressed -> switchTab(tab, Math.min(pageCount - 1, currentPage + 1)))
					.position(120, navY)
					.size(70, 20)
					.build();
			next.active = currentPage < pageCount - 1;
			addDrawableChild(next);
		}

		if (tab == Tab.DASHBOARD) {
			int bottom = height - 40;
			int buttonWidth = Math.min(200, width - 16);
			int buttonX = (width - buttonWidth) / 2;
			ButtonWidget restore = ButtonWidget.builder(Text.literal("Restore my settings"), pressed -> {
				GovernorService service = GovernorService.get();
				if (service != null) {
					service.workload().restoreAll();
				}
				refresh();
			}).position(buttonX, bottom - 44).size(buttonWidth, 20).build();
			restore.active = GovernorService.get() != null;
			addDrawableChild(restore);
			ButtonWidget emergency = ButtonWidget.builder(Text.literal("Emergency stop"), pressed -> {
				GovernorService service = GovernorService.get();
				if (service != null) {
					service.emergencyStop();
				}
				refresh();
			}).position(buttonX, bottom - 20).size(buttonWidth, 20).build();
			emergency.active = GovernorService.get() != null;
			addDrawableChild(emergency);
		}

		addDrawableChild(ButtonWidget.builder(Text.literal("Done"), pressed -> close())
				.position(width - 104, height - 28)
				.size(100, 20)
				.build());
	}

	private void switchTab(Tab target, int targetPage) {
		if (client != null) {
			client.setScreen(new GovernorScreen(parent, target, targetPage));
		}
	}

	@Override
	public void close() {
		config().save();
		if (client != null) {
			client.setScreen(parent);
		}
	}

	private List<RowFactory> rowsFor(Tab selected) {
		GovernorConfig cfg = config();
		List<RowFactory> rows = new ArrayList<>();
		switch (selected) {
			case GOVERNOR -> {
				rows.add(toggle("Automatic governance", () -> cfg.governorEnabled, value -> {
					cfg.governorEnabled = value;
					GovernorService service = GovernorService.get();
					if (!value && service != null) {
						service.workload().restoreAll();
					}
				}));
				rows.add(toggle("Monitoring only (no changes)", () -> cfg.monitoringOnly, value -> cfg.monitoringOnly = value));
				rows.add(slider("Target FPS", 30, 240, 5, () -> cfg.targetFps, value -> cfg.targetFps = value));
				rows.add(cycling("Aggressiveness", () -> aggressivenessLabel(cfg.aggressiveness), () -> {
					cfg.aggressiveness = (cfg.aggressiveness + 1) % 3;
				}));
				rows.add(slider("Watch headroom %", 40, 95, 1, () -> (int) Math.round(cfg.watchHeadroom * 100),
						value -> cfg.watchHeadroom = value / 100.0));
				rows.add(slider("Forecast headroom %", 50, 120, 1, () -> (int) Math.round(cfg.forecastWatchHeadroom * 100),
						value -> cfg.forecastWatchHeadroom = value / 100.0));
				rows.add(slider("Frame-time watch factor x100", 105, 200, 1,
						() -> (int) Math.round(cfg.frameTimeWatchFactor * 100),
						value -> cfg.frameTimeWatchFactor = value / 100.0));
				rows.add(slider("Frame-time reduce factor x100", 105, 300, 1,
						() -> (int) Math.round(cfg.frameTimeReduceFactor * 100),
						value -> cfg.frameTimeReduceFactor = value / 100.0));
				rows.add(slider("Frame-time high factor x100", 110, 500, 1,
						() -> (int) Math.round(cfg.frameTimeHighFactor * 100),
						value -> cfg.frameTimeHighFactor = value / 100.0));
				rows.add(slider("Spike threshold count", 1, 50, 1, () -> cfg.spikeCountThreshold,
						value -> cfg.spikeCountThreshold = value));
				rows.add(slider("Minimum stability %", 10, 100, 5,
						() -> (int) Math.round(cfg.minStabilityPercent),
						value -> cfg.minStabilityPercent = value));
				rows.add(slider("Confirm condition ms", 500, 10000, 250, () -> cfg.minConditionMillis,
						value -> cfg.minConditionMillis = value));
				rows.add(slider("Minimum state ms", 500, 30000, 500, () -> cfg.minStateMillis,
						value -> cfg.minStateMillis = value));
				rows.add(slider("Change cooldown ms", 2000, 60000, 1000, () -> cfg.cooldownMillis,
						value -> cfg.cooldownMillis = value));
				rows.add(slider("Recovery step ms", 3000, 120000, 1000, () -> cfg.recoveryStepMillis,
						value -> cfg.recoveryStepMillis = value));
				rows.add(toggle("Control particles", () -> cfg.controlParticles, value -> cfg.controlParticles = value));
				rows.add(toggle("Control entity distance", () -> cfg.controlEntityDistance, value -> cfg.controlEntityDistance = value));
				rows.add(toggle("Control render distance", () -> cfg.controlRenderDistance, value -> cfg.controlRenderDistance = value));
				rows.add(toggle("Control frame-rate limit", () -> cfg.controlFpsCap, value -> cfg.controlFpsCap = value));
				rows.add(slider("Minimum render distance", 2, 16, 1, () -> cfg.minRenderDistance,
						value -> cfg.minRenderDistance = value));
				rows.add(slider("Maximum render distance reduction", 0, 16, 1, () -> cfg.maxRenderDistanceReduction,
						value -> cfg.maxRenderDistanceReduction = value));
				rows.add(slider("Minimum frame-rate limit", 20, 120, 5, () -> cfg.minFpsCap, value -> cfg.minFpsCap = value));
				rows.add(action("Restore my Minecraft settings now", () -> {
					GovernorService service = GovernorService.get();
					if (service != null) {
						service.workload().restoreAll();
					}
				}));
				rows.add(action("Emergency stop (disable + restore)", () -> {
					GovernorService service = GovernorService.get();
					if (service != null) {
						service.emergencyStop();
					} else {
						cfg.governorEnabled = false;
					}
				}));
			}
			case MONITORING -> {
				rows.add(toggle("Monitoring enabled", () -> cfg.monitorEnabled, value -> cfg.monitorEnabled = value));
				rows.add(slider("Thermal polling ms (min 1000)", 1000, 5000, 500, () -> cfg.thermalPollingIntervalMillis,
						value -> cfg.thermalPollingIntervalMillis = value));
				rows.add(slider("Frame history window", 60, 600, 20, () -> cfg.frameHistoryFrames,
						value -> cfg.frameHistoryFrames = value));
				rows.add(toggle("Diagnostic logging", () -> cfg.diagnosticLogging, value -> cfg.diagnosticLogging = value));
				rows.add(action("Reset frame statistics", () -> {
					GovernorService service = GovernorService.get();
					if (service != null) {
						service.frameMonitor().reset();
					}
				}));
			}
			case HUD -> {
				rows.add(toggle("HUD enabled", () -> cfg.hudEnabled, value -> cfg.hudEnabled = value));
				rows.add(cycling("HUD position", () -> cfg.hudPosition, () -> cfg.hudPosition = nextPosition(cfg.hudPosition)));
				rows.add(slider("HUD scale x100", 50, 250, 5, () -> (int) Math.round(cfg.hudScale * 100),
						value -> cfg.hudScale = value / 100.0));
				rows.add(toggle("Show FPS", () -> cfg.hudShowFps, value -> cfg.hudShowFps = value));
				rows.add(toggle("Show frame interval", () -> cfg.hudShowFrameInterval, value -> cfg.hudShowFrameInterval = value));
				rows.add(toggle("Show thermal status", () -> cfg.hudShowThermal, value -> cfg.hudShowThermal = value));
				rows.add(toggle("Show headroom", () -> cfg.hudShowHeadroom, value -> cfg.hudShowHeadroom = value));
				rows.add(toggle("Show 10s forecast", () -> cfg.hudShowForecast, value -> cfg.hudShowForecast = value));
				rows.add(toggle("Show governor level", () -> cfg.hudShowLevel, value -> cfg.hudShowLevel = value));
			}
			default -> {
				// Dashboard and About have no rows.
			}
		}
		return rows;
	}

	private RowFactory toggle(String label, Supplier<Boolean> getter, Consumer<Boolean> setter) {
		return (x, y, width) -> ButtonWidget.builder(Text.literal(label + ": " + (getter.get() ? "ON" : "OFF")), pressed -> {
			setter.accept(!getter.get());
			config().validate();
			config().save();
			GovernorService service = GovernorService.get();
			if (service != null) {
				service.applyConfigToMonitors();
			}
			refresh();
		}).position(x, y).size(width, ROW_HEIGHT - 2).build();
	}

	private RowFactory cycling(String label, Supplier<String> valueLabel, Runnable advance) {
		return (x, y, width) -> ButtonWidget.builder(Text.literal(label + ": " + valueLabel.get()), pressed -> {
			advance.run();
			config().validate();
			config().save();
			GovernorService service = GovernorService.get();
			if (service != null) {
				service.applyConfigToMonitors();
			}
			refresh();
		}).position(x, y).size(width, ROW_HEIGHT - 2).build();
	}

	private RowFactory action(String label, Runnable action) {
		return (x, y, width) -> ButtonWidget.builder(Text.literal(label), pressed -> {
			action.run();
			config().save();
			refresh();
		}).position(x, y).size(width, ROW_HEIGHT - 2).build();
	}

	private RowFactory slider(String label, int min, int max, int step, Supplier<Integer> getter, Consumer<Integer> setter) {
		return (x, y, width) -> new ValueSlider(x, y, width, ROW_HEIGHT - 2, label, min, max, step, getter, value -> {
			setter.accept(value);
			config().validate();
			config().save();
			GovernorService service = GovernorService.get();
			if (service != null) {
				service.applyConfigToMonitors();
			}
		});
	}

	private void refresh() {
		if (client != null) {
			client.setScreen(new GovernorScreen(parent, tab, page));
		}
	}

	private static String aggressivenessLabel(int value) {
		return switch (value) {
			case 0 -> "Gentle";
			case 2 -> "Assertive";
			default -> "Balanced";
		};
	}

	private static String nextPosition(String current) {
		return switch (current) {
			case "TOP_LEFT" -> "TOP_RIGHT";
			case "TOP_RIGHT" -> "BOTTOM_RIGHT";
			case "BOTTOM_RIGHT" -> "BOTTOM_LEFT";
			default -> "TOP_LEFT";
		};
	}

	@Override
	public void render(DrawContext context, int mouseX, int mouseY, float delta) {
		super.render(context, mouseX, mouseY, delta);
		context.drawCenteredTextWithShadow(textRenderer, title, width / 2, 8, 0xFFFFFF);
		if (tab == Tab.DASHBOARD) {
			renderDashboard(context);
		} else if (tab == Tab.ABOUT) {
			renderAbout(context);
		}
	}

	private void renderDashboard(DrawContext context) {
		GovernorService service = GovernorService.get();
		int left = Math.max(8, (width - 320) / 2);
		int y = 52;
		int lineHeight = 10;
		if (service == null) {
			context.drawTextWithShadow(textRenderer, Text.literal("Governor not running"), left, y, 0xFF5555);
			return;
		}
		FrameTimeStats stats = service.frameMonitor().stats();
		ThermalSnapshot thermal = service.thermalMonitor().snapshot();
		GovernorDecision decision = service.decision();

		y = draw(context, left, y, lineHeight, formatFpsSummary(stats, service.effectiveTarget().effectiveFps()), 0xCCFFCC);
		y = draw(context, left, y, lineHeight, String.format(Locale.ROOT,
				"1%% low %.1f ms (%.1f FPS)   worst %.1f ms   spikes %d",
				stats.onePercentLowMillis(), stats.onePercentLowFps(), stats.worstMillis(), stats.spikes()), 0xCCFFCC);
		y = draw(context, left, y, lineHeight, String.format(Locale.ROOT,
				"Stability %.1f%%   deviation %.2f ms   samples %d",
				stats.stabilityPercent(), stats.standardDeviationMillis(), stats.sampleCount()), 0xCCFFCC);
		y += 3;

		if (thermal.available()) {
			String status = thermal.status() != null ? thermal.status().name() : "unknown";
			y = draw(context, left, y, lineHeight, String.format(Locale.ROOT, "Thermal status %s   trend %s   sample age %.1fs",
					status, thermal.trend().name().toLowerCase(Locale.ROOT), thermal.ageMillis() / 1000.0), 0xFFDD55);
			y = draw(context, left, y, lineHeight, String.format(Locale.ROOT,
					"Headroom %s   10s forecast %s%s",
					formatHeadroom(thermal.hasHeadroom(), thermal.currentHeadroom()),
					formatHeadroom(thermal.hasForecast(), thermal.forecastHeadroom()),
					thermal.isPartial() ? "   (status only)" : ""), 0xFFDD55);
		} else {
			y = draw(context, left, y, lineHeight, "Thermal telemetry unavailable: frame-time-only mode", 0xFFAA55);
		}
		y = draw(context, left, y, lineHeight, "Provider: " + thermal.providerName(), 0xAAAAAA);
		if (!thermal.available() && thermal.unavailableReason() != null) {
			y = draw(context, left, y, lineHeight, "Reason: " + trim(thermal.unavailableReason(), 60), 0xAAAAAA);
		}
		y += 3;

		y = draw(context, left, y, lineHeight, "Effective target " + service.effectiveTarget().summary(), 0x66CCFF);
		y = draw(context, left, y, lineHeight, String.format(Locale.ROOT,
				"Governor state %s   reduction level %d%s",
				decision.state().displayName(), decision.controlLevel(),
				config().monitoringOnly ? " (monitoring only)" : ""), 0x66CCFF);
		y = draw(context, left, y, lineHeight, "Thermal pressure " + String.format(Locale.ROOT, "%.2f", decision.thermalPressure())
				+ "   frame pressure " + String.format(Locale.ROOT, "%.2f", decision.framePressure()), 0x66CCFF);
		y = draw(context, left, y, lineHeight, "Why: " + trim(decision.reason(), 68), 0x66CCFF);
		y = draw(context, left, y, lineHeight, "Last action: " + trim(service.lastAction(), 60), 0x66CCFF);
		y = draw(context, left, y, lineHeight, "Applied settings: " + trim(service.workload().describeApplied(), 60), 0x66CCFF);
	}

	/** Formats the dashboard FPS summary line. The effective target is an integer FPS value. */
	static String formatFpsSummary(FrameTimeStats stats, int targetFps) {
		return String.format(Locale.ROOT, "FPS %.1f   interval %.1f ms   avg %.1f ms   target %d FPS",
				stats.effectiveFps(), stats.lastIntervalMillis(), stats.averageMillis(), targetFps);
	}

	private void renderAbout(DrawContext context) {
		String[] lines = {
				"Thermal & Frame-Time Governor " + ThermalFrameGovernor.MOD_VERSION,
				"Minecraft " + ThermalFrameGovernor.MINECRAFT_TARGET + " / Fabric Loader",
				"Android-aware adaptive performance governor (client side only).",
				"Combines Android thermal status, headroom and forecast",
				"with client-loop frame-time statistics, then adjusts",
				"particles, entity distance, render distance and the",
				"frame-rate limit to hold sustainable performance.",
				"",
				"Platform: " + ThermalProviderFactory.describePlatform(),
				"Provider: " + providerLine(),
				"Mode: " + modeLine()
		};
		int left = Math.max(8, (width - 320) / 2);
		int y = 56;
		for (String line : lines) {
			context.drawTextWithShadow(textRenderer, Text.literal(line), left, y, 0xDDDDDD);
			y += 11;
		}
	}

	private String providerLine() {
		GovernorService service = GovernorService.get();
		return service == null ? "not available" : service.thermalMonitor().providerName();
	}

	private String modeLine() {
		GovernorConfig cfg = config();
		if (!cfg.governorEnabled) {
			return "monitoring, governor off";
		}
		return cfg.monitoringOnly ? "monitoring only" : "adaptive governance";
	}

	private int draw(DrawContext context, int x, int y, int lineHeight, String text, int color) {
		context.drawTextWithShadow(textRenderer, Text.literal(text), x, y, color);
		return y + lineHeight;
	}

	private static String trim(String text, int max) {
		if (text == null) {
			return "-";
		}
		return text.length() <= max ? text : text.substring(0, max - 1) + "…";
	}

	private static String formatHeadroom(boolean present, double value) {
		return present ? String.format(Locale.ROOT, "%.2f", value) : "n/a";
	}

	@Override
	public boolean shouldPause() {
		return false;
	}

	/** Integer slider with a fixed step, sized for touch input. */
	private static final class ValueSlider extends SliderWidget {
		private final String label;
		private final int min;
		private final int max;
		private final int step;
		private final Consumer<Integer> onChange;

		private ValueSlider(int x, int y, int width, int height, String label, int min, int max, int step,
				Supplier<Integer> getter, Consumer<Integer> onChange) {
			super(x, y, width, height, Text.literal(label), progress(getter.get(), min, max));
			this.label = label;
			this.min = min;
			this.max = Math.max(min + Math.max(1, step), max);
			this.step = Math.max(1, step);
			this.onChange = onChange;
			updateMessage();
		}

		private static double progress(int value, int min, int max) {
			if (max <= min) {
				return 0.0;
			}
			return Math.max(0.0, Math.min(1.0, (value - min) / (double) (max - min)));
		}

		private int currentValue() {
			int raw = (int) Math.round(min + value * (max - min));
			return Math.round((float) raw / step) * step;
		}

		@Override
		protected void updateMessage() {
			setMessage(Text.literal(label + ": " + currentValue()));
		}

		@Override
		protected void applyValue() {
			onChange.accept(currentValue());
		}
	}
}
