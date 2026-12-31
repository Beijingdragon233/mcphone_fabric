package com.november.mcphone.platform.client;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.TextureFormat;
import com.november.mcphone.MCphone;
import com.november.mcphone.platform.client.port.PhoneGraphics;
import net.minecraft.client.Minecraft;

import java.awt.Rectangle;
import java.nio.ByteOrder;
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
        var target = Minecraft.getInstance().getMainRenderTarget();
        var texture = target.getColorTexture();
        if (texture == null || texture.getFormat() != TextureFormat.RGBA8) return;
        if (crop.x < 0 || crop.y < 0 || crop.x + crop.width > target.width || crop.y + crop.height > target.height) return;
        var device = RenderSystem.getDevice();
        var encoder = device.createCommandEncoder();
        int width = crop.width, height = crop.height;
        int bottom = target.height - crop.y - height;
        int usage = GpuBuffer.USAGE_COPY_DST | GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_HINT_CLIENT_STORAGE;
        long capacity = PhoneGraphics.readbackBytes(texture, width, height);
        var buffer = device.createBuffer(() -> "MCphone desktop", usage, capacity);
        try {
            var copyEncoder = encoder;
            encoder.copyTextureToBuffer(texture, buffer, 0, () -> {
                try {
                    int[] pixels = new int[width * height];
                    try (GpuBuffer.MappedView view = copyEncoder.mapBuffer(buffer, true, false)) {
                        view.data().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(pixels);
                    }
                    receiver.accept((x, y) -> pixels[(height - 1 - y) * width + x] | 0xFF000000);
                } catch (RuntimeException e) {
                    MCphone.LOGGER.warn("[MCphone] Could not read the desktop region", e);
                } finally {
                    buffer.close();
                }
            }, 0, crop.x, bottom, width, height);
        } catch (RuntimeException | Error e) {
            buffer.close();
            throw e;
        }
    }
}
