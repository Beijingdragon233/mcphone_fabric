# 下一版本
<!-- date: 2026-12-12 -->

## 简体中文

### 新增

- 新增 **Minecraft 26.4** 双端支持（Fabric 0.20.1 / Fabric API 0.169.3+26.4 与 NeoForge 26.4.0.0-beta），已适配 26.4 的 GUI 提取器（`GuiGraphicsExtractor` / `GuiPipeline.TEXTURED`）、动态纹理接口（`TextureResources` / `ExternalTextureProvider`）、`Slot.Section`、4 参 `KeyEvent`、客户端注册表与命令权限/参数校验（`PermissionProviderCheck` / `StringArgument`）。
- 接入 Minecraft 26.4 可用联动模组（Waystones / Balm / Shogi），其余尚未发布 26.4 版本的联动保持安全的运行期降级。

### 优化与修复

- 移除文件选择器中通过外部子进程拉起 PowerShell / osascript / zenity / kdialog 的逻辑，以及 `1.21.1-fabric` 中直接调用 `explorer.exe` 的子进程代码，统一改用纯 JVM 内实现（带独立置顶隐藏窗体的 Swing `JFileChooser` 与 JDK `Desktop.open`），消除平台自动审核误报风险，同时保留二次打开修复、目录记忆、缩略图与预览。
- 全部 Fabric 目标的内嵌外观库切换为纯 Java 的 `flatlaf:3.7.2:no-natives`，彻底移除模组包内的 `.dll` / `.so` / `.dylib` 原生二进制文件。

## English

### Added

- Added **Minecraft 26.4** support for both Fabric (Fabric Loader 0.20.1 / Fabric API 0.169.3+26.4) and NeoForge (26.4.0.0-beta), adapting to 26.4 GUI extractors (`GuiGraphicsExtractor` / `GuiPipeline.TEXTURED`), dynamic texture providers (`TextureResources` / `ExternalTextureProvider`), `Slot.Section`, 4-argument `KeyEvent`, client registries, and command permission/argument validation (`PermissionProviderCheck` / `StringArgument`).
- Enabled available 26.4 integrations (Waystones / Balm / Shogi) while keeping optional integrations without 26.4 releases safely inactive at runtime.

### Changed & Fixed

- Removed external child-process invocations (`powershell.exe`, `osascript`, `zenity`, `kdialog`, and `explorer.exe`) from the wallpaper image picker and `1.21.1-fabric` folder opener, using pure-JVM Swing `JFileChooser` (with the fixed top-most hidden owner frame, re-entrancy guard, directory memory, thumbnails, and preview) and JDK `Desktop.open` to avoid false-positive moderation flags.
- Switched all Fabric targets to the pure-Java `flatlaf:3.7.2:no-natives` artifact, eliminating bundled `.dll` / `.so` / `.dylib` native binaries from packaged JARs.
