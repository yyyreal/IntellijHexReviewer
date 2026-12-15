# Changelog

All notable changes to **Modern Hex Editor** will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html) (see [VERSIONING.md](VERSIONING.md)).

## [Unreleased]

## [1.1.0] - 2026-12-15

### Added
- **Embedded Structure Tree & One-Click Format Badge**: Added a built-in **Structure** tab in the right-side drawer with live node search/filtering, expand/collapse controls, canvas range highlighting, and a quick button to open the IDE Structure tool window (`Alt+7`). Clicking the toolbar format pill (e.g., `PNG File`) now expands and switches directly to the Structure tree.
- **Unified Modern Popup Menus**: Replaced all native Swing `JPopupMenu` instances (toolbar `Copy As`, editor right-click menu & nested `Copy As` submenu, language switcher, Strings menu, and Structure menu) with `ModernHexPopupMenu` styled consistently with `ModernHexTheme` (rounded pill hover states, icons, aligned shortcut hints, and full CJK font fallback).

### Changed
- **Default Auto Bytes-Per-Row**: Changed the default layout mode from fixed `16 B/row` to `Auto`, with exact multi-tier width calculation (`8 / 16 / 24 / 32`), scroll-offset anchoring during window/drawer resizes, and localized `Auto` display in Settings.

### 中文更新说明
- **新增内嵌「结构」页签与格式胶囊一键直达**：右侧抽屉新增内置 **结构 (Structure)** 树面板，支持节点实时筛选、全部展开/折叠、点击联动高亮十六进制区间以及一键跳转 IDE 原生结构窗口（`Alt+7`）；点击工具栏左上角格式胶囊（如 `PNG File`）可直接展开并切换到结构树。
- **全面统一弹出菜单视觉风格**：移除所有原生 Swing `JPopupMenu`，为工具栏 `复制为 (Copy As)`、编辑器右键菜单及子菜单、语言切换、字符串右键菜单与结构树右键菜单统一换装 `ModernHexTheme` 专属风格弹窗（圆角悬停高亮、图标与快捷键对齐、完整中文字体回退）。
- **每行字节数默认采用「自动宽度 (Auto)」**：打开文件默认按画布实际宽度精确适配 `8 / 16 / 24 / 32` 字节/行，并在缩放窗口或收起侧边栏时自动锚定当前阅读偏移，同时优化设置页显示。

## [1.0.2] - 2026-12-09

### Fixed
- Fixed bytes-per-row toolbar selector resetting to 8 B/row on editor open due to identical initial placeholder items and model-replacement event firing (`HexEditorView`).
- Fixed `HexBinaryDiffTool` fallback reading for virtual, non-local, and document-backed `DiffContent` inputs (such as VFS/Temp/JAR entries).
- Added 1440x900 light and dark Marketplace screenshots in `screenshots/`.

### 中文修复说明
- 修复打开文件时工具栏“每行字节数”下拉框因占位项相同及模型重建事件导致默认退回 `8 字节/行` 的问题，确保严格按设置默认显示 `16 字节/行`。
- 修复二进制 Diff 对比器对非本地文件（虚拟文件 / 内存文档 / JAR 内条目）的读取回退逻辑。
- 新增 4 张 `1440×900` 明暗主题高清展示截图至 `screenshots/`。

## [1.0.1] - 2026-12-09

### Added
- Added **Apache License 2.0** (`LICENSE`) and mandatory attribution `NOTICE` ("Originally developed by Yangyang Real").
- Bundled `META-INF/LICENSE` and `META-INF/NOTICE` directly inside the distributed plugin JAR/ZIP archive and updated plugin description and README licensing terms.

### 中文更新说明
- 正式添加 `Apache License 2.0` 开源协议（`LICENSE`）与版权归属说明文件（`NOTICE`，保留“Originally developed by Yangyang Real”原始署名要求），并将协议与署名文件自动打包进插件发布包 `META-INF/`。

## [1.0.0] - 2026-12-09

### Added
- 64-bit streaming virtual scrolling engine (`FileChannel` + adaptive chunk cache + background prefetching) for files up to multi-GB+.
- Modern JetBrains New UI / Islands-style dual Hex & ASCII canvas with semantic byte coloring, sticky headers, 8/16/32/Auto row widths, and ASCII / UTF-8 / Latin-1 / UTF-16LE decoding.
- Full inline nibble/ASCII editing in OVR and INS modes with piece-table deltas integrated into IntelliJ `UndoManager` (`Ctrl+Z` / `Ctrl+Shift+Z`), transactional save, read-only prompt, and 3-way external conflict dialog.
- Background search & replace (`Ctrl+F`) supporting hex byte/nibble wildcards (`FF ?? CD`, `F?`), ASCII, UTF-8, and UTF-16 LE/BE.
- Real-time Data Inspector with mutually highlighted Little Endian / Big Endian toggle, symmetric drag-selection inspection, 15+ decoded types, and double-click inline editing.
- Background String Discovery scanner and persistent project bookmarks (`Ctrl+B`) with color tags and auto-saved notes.
- 10 built-in binary structure parsers integrated into the IDE Structure view (PNG, ZIP/JAR/APK, Java `.class`, PE, ELF, Mach-O, PDF, WebAssembly, ISO 9660, Windows Minidump).
- Two-pane synchronized Binary Compare diff viewer and multi-format Copy As / Paste Preview (`C`, `Java`, `Kotlin`, `Python`, `Go`, `Hex Dump`, `Base64`).
- Native English and Simplified Chinese (`简体中文`) UI localization with live `EN / 中文` switcher and full CJK composite font fallback.

### 中文更新说明
- 首个正式版本发布（开发者：Yangyang Real）。
- 提供 64 位虚拟滚动超大文件浏览与编辑、现代化 New UI / Islands 界面、实时数据解析（含互斥高亮大小端序切换与左右双向对称选区解析）、带通配符高速查找替换、字符串扫描、持久化书签、10 种内置二进制结构解析、双窗格 Diff 对比及中英文实时切换与完整中文渲染支持。
