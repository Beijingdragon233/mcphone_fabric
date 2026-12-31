package com.november.mcphone.platform.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.november.mcphone.MCphone;
import com.november.mcphone.platform.client.port.PhoneGraphics;
import net.minecraft.client.Minecraft;

import java.awt.Rectangle;
import java.nio.ByteOrder;
import java.util.function.Consumer;
import java.util.function.IntBinaryOperator;

/** 26.4 的局部纹理回读：先提交拷贝，再在 fence 完成回调里映射读取并释放缓冲。 */
public final class PhoneDesktopCapture {
    private PhoneDesktopCapture() {}

    public static int[] targetSize() {
        var target = Minecraft.getInstance().gameRenderer.mainRenderTarget();
        return new int[]{target.width, target.height};
    }

    public static void capture(Rectangle crop, Consumer<IntBinaryOperator> receiver) {
        if (crop == null || crop.width <= 0 || crop.height <= 0) return;
        var target = Minecraft.getInstance().gameRenderer.mainRenderTarget();
        var texture = target.getColorTexture();
        if (texture == null || texture.getFormat() != GpuFormat.RGBA8_UNORM) return;
        if (crop.x < 0 || crop.y < 0 || crop.x + crop.width > target.width || crop.y + crop.height > target.height) return;
        var device = RenderSystem.getDevice();
        var encoder = device.createCommandEncoder();
        int width = crop.width, height = crop.height;
        int bottom = target.height - crop.y - height;
        int usage = GpuBuffer.USAGE_COPY_DST | GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_HINT_CLIENT_STORAGE;
        long capacity = PhoneGraphics.readbackBytes(texture, width, height);
        var buffer = device.createBuffer(() -> "MCphone desktop", usage, capacity);
        try {
            encoder.copyTextureToBuffer(texture, buffer, 0L, 0, crop.x, bottom, width, height);
            RenderSystem.queueFencedTask(() -> {
                try {
                    int[] pixels = new int[width * height];
                    try (GpuBufferSlice.MappedView view = buffer.map(true, false)) {
                        view.data().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(pixels);
                    }
                    receiver.accept((x, y) -> pixels[(height - 1 - y) * width + x] | 0xFF000000);
                } catch (RuntimeException e) {
                    MCphone.LOGGER.warn("[MCphone] Could not read the desktop region", e);
                } finally {
                    buffer.close();
                }
            });
        } catch (RuntimeException | Error e) {
            buffer.close();
            throw e;
        }
    }
}
