package dev.thermalgovernor.mixin;

import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.thermalgovernor.governor.GovernorService;

/**
 * Per-frame and per-tick hooks.
 *
 * <p>{@code MinecraftClient.render} is called exactly once per frame by the game loop and is
 * independent of the renderer, so it also works with VulkanMod. The measured interval therefore
 * includes any frame-rate-limit and VSync wait; it is not GPU time.</p>
 */
@Mixin(MinecraftClient.class)
public abstract class MinecraftClientMixin {
	@Inject(method = "render", at = @At("HEAD"))
	private void thermalGovernor$onFrame(boolean tick, CallbackInfo ci) {
		GovernorService service = GovernorService.get();
		if (service != null) {
			service.onFrame();
		}
	}

	@Inject(method = "tick", at = @At("TAIL"))
	private void thermalGovernor$onTick(CallbackInfo ci) {
		GovernorService service = GovernorService.get();
		if (service != null) {
			service.onTick();
		}
	}
}
