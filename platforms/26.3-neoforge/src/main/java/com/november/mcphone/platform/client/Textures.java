package com.november.mcphone.platform.client;

import com.mojang.blaze3d.platform.NativeImage;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

/**
 * 动态纹理与像素写入的版本接缝。
 */
public final class Textures {

    private Textures() {}

    public static DynamicTexture dynamicTexture(Supplier<String> label, NativeImage image) {
        return new DynamicTexture(label, image);
    }

    public static void registerDynamic(Identifier location, Supplier<String> label, NativeImage image) {
        Minecraft.getInstance().getTextureManager().register(location, dynamicTexture(label, image));
    }

    public static void releaseDynamic(Identifier location) {
        Minecraft.getInstance().getTextureManager().release(location);
    }

    public static void setPixelABGR(NativeImage image, int x, int y, int abgr) {
        image.setPixelABGR(x, y, abgr);
    }
}