package com.november.mcphone.platform.client;

import com.november.mcphone.platform.client.port.PhoneGraphics;
import net.minecraft.client.Minecraft;

import java.awt.Rectangle;
import java.util.function.Consumer;
import java.util.function.IntBinaryOperator;

/** 只回读设备区域的 GPU 纹理，向回调提供左上角原点的 ABGR 像素。 */
public final class PhoneDesktopCapture {
    private PhoneDesktopCapture() {}

    public static int[] targetSize() {
        var target = Minecraft.getInstance().getMainRenderTarget();
        return new int[]{target.width, target.height};
    }

    public static void capture(Rectangle crop, Consumer<IntBinaryOperator> receiver) {
        if (crop == null || crop.width <= 0 || crop.height <= 0) return;
        PhoneGraphics.captureDesktopRegion(crop.x, crop.y, crop.width, crop.height, receiver);
    }
}
