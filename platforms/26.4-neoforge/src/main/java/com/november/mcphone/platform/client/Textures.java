package com.november.mcphone.platform.client;

import com.mojang.blaze3d.platform.NativeImage;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;

/**
 * 26.4 动态纹理与像素写入的版本接缝。
 *
 * <p>26.4 移除了 {@code DynamicTexture}，改为 {@link TextureResources#from2dImage}
 * 上传显存并通过 {@link ExternalTextureProvider} 注册进 {@code TextureManager}。
 * {@link ExternalTextureProvider#releaseTexture} 为空操作，故本类跟踪已上传的
 * {@link TextureResources} 并在覆盖或释放时显式 {@code close()}。
 */
public final class Textures {

    private static final Map<Identifier, TextureResources> DYNAMIC_TEXTURES = new ConcurrentHashMap<>();

    private Textures() {}

    public static void registerDynamic(Identifier location, Supplier<String> label, NativeImage image) {
        TextureResources resources;
        try (NativeImage owned = image) {
            resources = TextureResources.from2dImage(label, owned);
        }
        Minecraft.getInstance().getTextureManager().registerProvider(
                location, new ExternalTextureProvider(resources));
        TextureResources previous = DYNAMIC_TEXTURES.put(location, resources);
        if (previous != null) {
            previous.close();
        }
    }

    public static void releaseDynamic(Identifier location) {
        Minecraft.getInstance().getTextureManager().release(location);
        TextureResources previous = DYNAMIC_TEXTURES.remove(location);
        if (previous != null) {
            previous.close();
        }
    }

    public static void setPixelABGR(NativeImage image, int x, int y, int abgr) {
        image.setPixelABGR(x, y, abgr);
    }
}