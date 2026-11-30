package com.november.mcphone.feature.settings;

import com.november.mcphone.core.PhonePlayerData;
import com.november.mcphone.core.net.MCphoneNetwork;
import com.november.mcphone.feature.settings.net.SyncWallpaperPacket;
import net.minecraft.server.level.ServerPlayer;

/**
 * 服务端 → 客户端壁纸同步入口。
 *
 * <p>客户端的当前壁纸名只存在内存缓存（{@code NetworkHandler.WakeholderData}）里，
 * 客户端重启后默认为空串；因此玩家登录进入世界时必须把存档里的壁纸名重新下发一次，
 * 否则重登后手机壁纸会退回默认背景。
 */
public final class WallpaperSync {

    private WallpaperSync() {}

    public static void syncTo(ServerPlayer player) {
        if (player == null) return;
        String wallpaper = WallpaperData.sanitize(
                PhonePlayerData.of(player).wallpaper().wallpaperFileName());
        MCphoneNetwork.sendToPlayer(player, new SyncWallpaperPacket(wallpaper));
    }
}
