package io.github.trini3.tff.client.mixin;

import io.github.trini3.tff.client.ScopeView;
import io.github.trini3.tff.client.hud.AmmoDisplay;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Draws a gun scope's overlay with the other camera overlays, hides the crosshair behind sights,
 * and draws the ammo display beside the hotbar.
 */
@Mixin(Hud.class)
public abstract class HudMixin {
	@Inject(method = "extractCameraOverlays", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;getTicksFrozen()I"))
	private void tff$scopeOverlay(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
		ScopeView.extract(graphics, deltaTracker);
	}

	@Inject(method = "extractItemHotbar", at = @At("TAIL"))
	private void tff$ammoDisplay(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
		AmmoDisplay.extract(graphics);
	}

	@Inject(method = "extractCrosshair", at = @At("HEAD"), cancellable = true)
	private void tff$hideCrosshairWhenAiming(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
		if (ScopeView.hidesCrosshair(Minecraft.getInstance().player)) {
			ci.cancel();
		}
	}
}
