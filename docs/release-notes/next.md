# 下一版本
<!-- date: 2026-12-01 -->

## 简体中文

### 修复

- 修复点击壁纸页「选择图片」选过一次自定义壁纸后无法再次选择的问题：改为优先拉起系统原生文件选择器（Windows 资源管理器对话框 / macOS Finder / Linux zenity 或 kdialog），默认筛选可选图片格式（`.png`），并增加并发防重入保护与修复后的 Swing 回退。
- 优化「选择图片」确认后的流程：按下确定后自动将图片复制到 `mcphone/wallpapers/`（若原文件已在该目录则直接复用，并修复连续重名编号），同时立即应用为当前壁纸。
- 修复重启客户端后已设置的自定义壁纸失效的问题：在玩家登录进入世界时同步已保存的壁纸配置，补齐死亡保留策略，并为客户端首次查询壁纸增加懒扫描兜底。

## English

### Fixed

- Fixed an issue where clicking "Pick image" in the wallpaper settings worked only once and stopped responding on subsequent attempts: replaced the broken double-window Swing dialog with a native OS file picker (Windows File Explorer / macOS Finder / Linux zenity or kdialog) that defaults to selectable `.png` files, with re-entrancy protection and a fixed Swing fallback.
- Improved the wallpaper picking flow so confirming a selection automatically copies the image into `mcphone/wallpapers/` (reusing files already inside the folder and fixing repeated collision suffixes) and immediately applies it as the active wallpaper.
- Fixed custom wallpapers resetting after restarting the client by syncing the player's saved wallpaper on login, preserving wallpaper selection across death, and lazily scanning the wallpaper directory on first lookup if needed.
