# MCphone next
<!-- date: 2026-12-12 -->

## 简体中文

### 修复

- 修复在 Minecraft 默认 `java.awt.headless=true` 环境下点击壁纸页「选择图片」触发 `HeadlessException` 导致无响应的问题：
  - Minecraft 26.3 / 26.4（Fabric 与 NeoForge）通过内置 LWJGL SDL3 原生文件对话框（`SDLDialog.SDL_ShowFileDialogWithProperties`）弹出系统文件选择器，完全绕开 AWT/Swing、零外部进程、零额外原生动态库，直接挂载到游戏主窗口。
  - 26.2 及以下版本在客户端早期加载 `WallpaperStore` 时按桌面环境提前重置 `java.awt.headless=false`，并在进入 Swing 前检查 headless 状态，避免异常静默失败。

## English

### Fixed

- Fixed clicking "Pick Image" on the wallpaper picker silently failing with `java.awt.HeadlessException` under Minecraft's default `java.awt.headless=true` startup property:
  - On Minecraft 26.3 and 26.4 (Fabric & NeoForge), `ImagePicker` now uses Minecraft's bundled LWJGL SDL3 native file dialog (`SDLDialog.SDL_ShowFileDialogWithProperties`) attached to the game window — completely bypassing AWT/Swing with zero external child processes and zero bundled native binaries.
  - On 26.2 and earlier targets, `WallpaperStore` resets `java.awt.headless=false` early on desktop client startup before AWT initialization, and `ImagePicker` checks `GraphicsEnvironment.isHeadless()` cleanly before opening the Swing fallback.
