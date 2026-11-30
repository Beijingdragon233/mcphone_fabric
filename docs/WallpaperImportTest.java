package com.november.mcphone.feature.settings.client;

import com.november.mcphone.feature.settings.WallpaperData;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 壁纸导入（{@link WallpaperStore#importFileTo}）的断言测试：
 * 守住外部复制、连续重名编号（不再拼出 {@code -2-3.png}）、同目录免重复复制以及服务端文件名合法性。
 */
public class WallpaperImportTest {

    static int checks = 0;
    static final List<String> failures = new ArrayList<>();

    static void check(boolean ok, String what) {
        checks++;
        if (!ok) failures.add(what);
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("mcphone-wp-import-test");
        Path sourceDir = root.resolve("source");
        Path wallpaperDir = root.resolve("wallpapers");
        Files.createDirectories(sourceDir);

        try {
            byte[] pngBytes = new byte[]{(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
            Path first = sourceDir.resolve("风景.png");
            Files.write(first, pngBytes);

            // 1. 首次导入：复制到壁纸目录，保持原名
            String name1 = WallpaperStore.importFileTo(first, wallpaperDir);
            check("风景.png".equals(name1), "首次导入应返回 风景.png，实际 " + name1);
            check(Files.isRegularFile(wallpaperDir.resolve("风景.png")), "目标壁纸文件应存在");
            check(!WallpaperData.sanitize(name1).isEmpty(), "导入结果应通过服务端 sanitize 校验");

            // 2. 再次导入同名外部文件：应按 -2、-3 递增，而非 -2-3
            String name2 = WallpaperStore.importFileTo(first, wallpaperDir);
            check("风景-2.png".equals(name2), "第二次同名导入应返回 风景-2.png，实际 " + name2);
            String name3 = WallpaperStore.importFileTo(first, wallpaperDir);
            check("风景-3.png".equals(name3), "第三次同名导入应返回 风景-3.png，实际 " + name3);

            // 3. 直接选中壁纸目录里已有的文件：直接复用，不再生成新副本
            String reused = WallpaperStore.importFileTo(wallpaperDir.resolve("风景.png"), wallpaperDir);
            check("风景.png".equals(reused), "选中壁纸目录内已有文件应直接复用，实际 " + reused);
            check(!Files.exists(wallpaperDir.resolve("风景-4.png")), "复用壁纸目录内文件不应创建副本");

            // 4. 非 PNG 文件应被拒绝
            Path jpg = sourceDir.resolve("photo.jpg");
            Files.write(jpg, new byte[]{1, 2, 3});
            check(WallpaperStore.importFileTo(jpg, wallpaperDir) == null, "非 PNG 文件应被拒绝");
            check(WallpaperStore.importFileTo(sourceDir.resolve("missing.png"), wallpaperDir) == null,
                    "不存在的文件应返回 null");
        } finally {
            try (var stream = Files.walk(root)) {
                stream.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                    try { Files.deleteIfExists(p); } catch (Exception ignored) { }
                });
            }
        }

        if (!failures.isEmpty()) {
            System.out.println("FAIL " + failures.size() + " / " + checks);
            for (String f : failures) System.out.println("  - " + f);
            System.exit(1);
        }
        System.out.println("PASS " + checks + " checks");
    }
}
