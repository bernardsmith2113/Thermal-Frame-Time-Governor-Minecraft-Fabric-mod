package dev.thermalgovernor.hud;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;

import dev.thermalgovernor.config.GovernorConfig;
import dev.thermalgovernor.governor.GovernorDecision;
import dev.thermalgovernor.governor.GovernorService;
import dev.thermalgovernor.telemetry.ThermalSnapshot;
import dev.thermalgovernor.telemetry.frame.FrameTimeStats;

/**
 * Optional on-screen overlay. It is drawn with the Minecraft GUI API only (no OpenGL calls), so it
 * works with VulkanMod and with the vanilla renderer.
 *
 * <p>The overlay is small and stays in a corner by default so it does not cover touch controls.</p>
 */
public final class GovernorHud {
	private GovernorHud() {
	}

	public static void render(DrawContext context) {
		GovernorService service = GovernorService.get();
		if (service == null) {
			return;
		}
		GovernorConfig config = service.config();
		if (!config.hudEnabled) {
			return;
		}
		MinecraftClient client = MinecraftClient.getInstance();
		if (client == null || client.textRenderer == null) {
			return;
		}

		List<String> lines = buildLines(config, service);
		if (lines.isEmpty()) {
			return;
		}

		int lineHeight = 10;
		int padding = 3;
		int width = 0;
		for (String line : lines) {
			width = Math.max(width, client.textRenderer.getWidth(line));
		}
		int height = lines.size() * lineHeight;
		int screenWidth = client.getWindow().getScaledWidth();
		int screenHeight = client.getWindow().getScaledHeight();
		int margin = 4;

		boolean right = config.hudPosition.endsWith("RIGHT");
		boolean bottom = config.hudPosition.startsWith("BOTTOM");
		int x = right ? screenWidth - width - margin - padding : margin + padding;
		int y = bottom ? screenHeight - height - margin - padding : margin + padding;

		double scale = config.hudScale;
		org.joml.Matrix3x2fStack matrices = context.getMatrices();
		matrices.pushMatrix();
		matrices.translate((float) x, (float) y);
		matrices.scale((float) scale, (float) scale);

		context.fill(-padding, -padding, width + padding, height + padding, 0x80101010);
		int drawY = 0;
		for (String line : lines) {
			context.drawTextWithShadow(client.textRenderer, Text.literal(line), 0, drawY, colorFor(line));
			drawY += lineHeight;
		}
		matrices.popMatrix();
	}

	private static int colorFor(String line) {
		String lower = line.toLowerCase(Locale.ROOT);
		if (lower.startsWith("governor")) {
			return 0xFF66CCFF;
		}
		if (lower.startsWith("thermal")) {
			return 0xFFFFDD55;
		}
		if (lower.startsWith("fps")) {
			return 0xFFCCFFCC;
		}
		return 0xFFFFFFFF;
	}

	private static List<String> buildLines(GovernorConfig config, GovernorService service) {
		List<String> lines = new ArrayList<>(6);
		FrameTimeStats stats = service.frameMonitor().stats();
		ThermalSnapshot thermal = service.thermalMonitor().snapshot();
		GovernorDecision decision = service.decision();

		if (config.hudShowFps) {
			lines.add(String.format(Locale.ROOT, "FPS %.1f (1%% low %.1f)",
					stats.effectiveFps(), stats.onePercentLowFps()));
		}
		if (config.hudShowFrameInterval) {
			lines.add(String.format(Locale.ROOT, "Frame %.1f ms avg, %.1f ms 1%% low",
					stats.averageMillis(), stats.onePercentLowMillis()));
		}
		if (config.hudShowThermal) {
			if (thermal.available() && thermal.status() != null) {
				lines.add("Thermal " + thermal.status().name());
			} else {
				lines.add("Thermal unavailable");
			}
		}
		if (config.hudShowHeadroom && thermal.available() && thermal.hasHeadroom()) {
			lines.add(String.format(Locale.ROOT, "Headroom %.2f (%s)",
					thermal.currentHeadroom(), thermal.trend().name().toLowerCase(Locale.ROOT)));
		}
		if (config.hudShowForecast && thermal.hasForecast()) {
			lines.add(String.format(Locale.ROOT, "Forecast 10s %.2f", thermal.forecastHeadroom()));
		}
		if (config.hudShowLevel) {
			lines.add("Governor " + decision.state().displayName() + " L" + decision.controlLevel());
		}
		return lines;
	}
}
