package com.november.mcphone.platform.client;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;

import java.awt.Rectangle;
import java.util.function.Consumer;
import java.util.function.IntBinaryOperator;

/** 读取最后一帧渲染结果中的设备区域，向回调提供左上角原点的 ABGR 像素。 */
public final class PhoneDesktopCapture {
    private PhoneDesktopCapture() {}

    public static int[] targetSize() {
        var target = Minecraft.getInstance().getMainRenderTarget();
        return new int[]{target.width, target.height};
    }

    public static void capture(Rectangle crop, Consumer<IntBinaryOperator> receiver) {
        if (crop == null || crop.width <= 0 || crop.height <= 0) return;
        var target = Minecraft.getInstance().getMainRenderTarget();
        try (NativeImage image = Screenshot.takeScreenshot(target)) {
            if (image.getWidth() != target.width || image.getHeight() != target.height
                    || crop.x < 0 || crop.y < 0 || crop.x + crop.width > image.getWidth()
                    || crop.y + crop.height > image.getHeight()) return;
            // NativeImage 左上角即画面左上角（Screenshot 已完成上下翻转），getPixelRGBA 返回 ABGR。
            int left = crop.x, top = crop.y;
            receiver.accept((x, y) -> image.getPixelRGBA(left + x, top + y));
        }
    }
}
