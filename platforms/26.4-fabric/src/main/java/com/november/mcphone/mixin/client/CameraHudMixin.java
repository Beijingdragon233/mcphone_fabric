package com.november.mcphone.mixin.client;

import com.november.mcphone.feature.camera.client.CameraHandler;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 26.4 Fabric 相机 HUD 注入：26.4 的 {@code Hud.extractRenderState} 仅接收
 * {@link GuiGraphicsExtractor}（不再单独传入 {@code DeltaTracker}）。
 */
@Mixin(Hud.class)
public abstract class CameraHudMixin {

    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void mcphone$renderCameraOverlay(GuiGraphicsExtractor graphics, CallbackInfo ci) {
        CameraHandler.onRenderGui(graphics);
    }
}
