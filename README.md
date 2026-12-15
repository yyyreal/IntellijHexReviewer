# Modern Hex Editor (`IntellijHexReviewer`)

[![JetBrains Marketplace](https://img.shields.io/jetbrains/plugin/v/37190.svg?label=JetBrains%20Marketplace&logo=jetbrains)](https://plugins.jetbrains.com/plugin/37190)
[![Downloads](https://img.shields.io/jetbrains/plugin/d/37190.svg?label=Downloads)](https://plugins.jetbrains.com/plugin/37190)
[![Rating](https://img.shields.io/jetbrains/plugin/r/rating/37190.svg?label=Rating)](https://plugins.jetbrains.com/plugin/37190)
[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](LICENSE)

**JetBrains Marketplace / 插件商店主页:** [Get Modern Hex Editor from JetBrains Marketplace](https://plugins.jetbrains.com/plugin/37190)  
**Developer / 开发者:** Yangyang Real  
**Current Version / 当前版本:** `1.1.0` (see [VERSIONING.md](VERSIONING.md) & [CHANGELOG.md](CHANGELOG.md))  
**License / 开源协议:** [Apache License 2.0](LICENSE) (with [NOTICE](NOTICE))  
**Supported IDEs / 兼容 IDE:** JetBrains IDEs `2025.1+` (IntelliJ IDEA, CLion, PyCharm, Rider, GoLand, WebStorm, RustRover, Android Studio)

---

## English Overview

**Modern Hex Editor** is a modern, high-performance binary editor and structure inspector designed to blend natively into JetBrains New UI / Islands themes while opening multi-GB files instantaneously.

### Key Highlights
- **Unlimited File Size Virtual Scrolling**: 64-bit `FileChannel` + adaptive chunk cache + background prefetching handles files from bytes to multi-GB+ without loading full contents into memory.
- **Modern JetBrains Islands UI & Bilingual Switch (`EN / 中文`)**: Theme-aware light/dark colors, semantic byte coloring, sticky headers, 8/16/32/Auto bytes-per-row, ASCII/UTF-8/Latin-1/UTF-16LE views, and instant switching via toolbar or **Settings | Tools | Hex Editor**.
- **Full Inline Editing & Native IDE Undo/Redo**: Nibble-accurate Hex & ASCII editing in **OVR** and **INS** modes, layout-independent hex input, constant-memory piece-table integrated with IDE `UndoManager` (`Ctrl+Z` / `Ctrl+Shift+Z`), atomic transactional saves, read-only prompt, and 3-way external file conflict resolution.
- **Fast Search & Replace (`Ctrl+F`, `F3` / `Shift+F3`)**: Hex with byte/nibble wildcards (`FF ?? CD`, `F?`), ASCII, UTF-8, and UTF-16 LE/BE powered by a streaming Boyer-Moore-Horspool search engine.
- **Symmetric Real-Time Data Inspector**: Mutually highlighted **Little Endian (LE) / Big Endian (BE)** switch, symmetric block inspection regardless of drag direction, 15+ types (Binary, Octal, Int/UInt 8–64, Float 32/64, Unix Time32, ASCII, UTF-8/16, ULEB128/SLEB128), and double-click inline value editing.
- **String Discovery & Persistent Bookmarks (`Ctrl+B`)**: Cancelable multi-encoding string scanner and color-tagged project bookmarks (`modernHexEditorBookmarks.xml`) with auto-saving notes.
- **10 Built-in Binary Structure Parsers**: Browse parsed trees directly in the embedded right-side **Structure** tab (one-click via the toolbar format badge) or the IDE **Structure** tool window (`Alt+7`), with live filtering and canvas highlights for **PNG**, **ZIP/JAR/APK**, **Java `.class`**, **PE (`.exe`/`.dll`)**, **ELF**, **Mach-O / Fat**, **PDF**, **WebAssembly (`.wasm`)**, **ISO 9660**, and **Windows Minidump (`.dmp`)**.
- **Two-Pane Binary Compare & Developer Export**: Synchronized Diff view + Copy As C, Java, Kotlin, Python, Go arrays, Hex Dump, Base64, and validated paste preview.

---

## 中文介绍

**Modern Hex Editor** 是一款专为 JetBrains IDE 打造的现代化、高性能十六进制编辑器与二进制结构分析插件，原生适配 JetBrains New UI / Islands 视觉风格，并内置简体中文与英文实时切换。

### 核心亮点功能
- **超大文件秒开与 64 位虚拟滚动**：基于 `FileChannel` 分片缓存与后台预读引擎，零内存压力流畅浏览和编辑从数字节到数 GB+ 的大型二进制文件。
- **现代化双栏画布与中英实时切换**：明暗主题自适应、语义字节着色、固定表头、支持 `8 / 16 / 32 / 自适应` 每行字节数以及 `ASCII / UTF-8 / Latin-1 / UTF-16LE` 解码列，工具栏点击 `中文 / EN` 即时切换全界面语言。
- **完整内联编辑与 IDE 原生撤销栈**：支持覆盖（OVR）与插入（INS）双模式编辑、物理键码输入（不依赖系统输入法布局）、增量片表完美对接 IDE 原生 `Ctrl+Z` / `Ctrl+Shift+Z`、`Ctrl+S` 原子保存与外部修改三方冲突处理。
- **高速查找替换（`Ctrl+F`）**：支持字节与半字节通配符（如 `FF ?? CD`、`F?`）及 ASCII / UTF-8 / UTF-16 LE/BE 后台流式搜索与批量替换。
- **实时数据解析器（对称选区 & 互斥端序高亮）**：`小端序 (LE)` / `大端序 (BE)` 分段互斥高亮切换，鼠标左向右或右向左拖动均按选区起始偏移对称解码，支持 15+ 种数据类型与双击原地修改回写。
- **字符串扫描与持久化书签（`Ctrl+B`）**：异步扫描多编码字符串并一键定位，支持彩色命名书签与备注自动保存。
- **内置 10 种二进制格式结构树**：支持在插件右侧内置 **结构** 页签（点击左上角格式胶囊一键直达）或 IDE **Structure** 工具窗口（`Alt+7`）中实时筛选浏览并在画布高亮标注 **PNG、ZIP/JAR/APK、Java Class、PE、ELF、Mach-O、PDF、WebAssembly、ISO 9660、Windows Minidump**。
- **双窗格二进制对比与代码级复制**：提供基于 Myers 对齐的 Diff 对比工具，并支持导出为 C/Java/Kotlin/Python/Go 数组、Hex Dump、Base64 及安全粘贴预览。

---

## Installation & Marketplace Widget / 安装与网页推荐嵌入

- **JetBrains Marketplace (Recommended / 推荐)**:  
  Open **Settings | Plugins | Marketplace**, search for **Modern Hex Editor**, and click **Install**, or visit the [JetBrains Marketplace Plugin Page](https://plugins.jetbrains.com/plugin/37190).

<details>
<summary>Embed on Your Blog or Docs Site / 在个人网站或文档中嵌入官方推荐卡片与安装按钮 (HTML)</summary>

> Note: GitHub strips `<script>` and `<iframe>` tags in `README.md` for security, so GitHub uses the live Marketplace badges at the top. On your own website/blog/docs page, paste either snippet below:

**Embeddable Plugin Card / 插件推荐卡片:**
```html
<div id="modern-hex-editor-card"></div>
<script src="https://plugins.jetbrains.com/assets/scripts/mp-widget.js"></script>
<script>
  MarketplaceWidget.setupMarketplaceWidget('card', 37190, "#modern-hex-editor-card");
</script>
```

**Embeddable "Install Plugin" Button / 安装按钮:**
```html
<div id="modern-hex-editor-install"></div>
<script src="https://plugins.jetbrains.com/assets/scripts/mp-widget.js"></script>
<script>
  MarketplaceWidget.setupMarketplaceWidget('install', 37190, "#modern-hex-editor-install");
</script>
```

</details>

---

## Build, Verify & Release / 构建、校验与发布

```powershell
# Run tests, descriptor & structure validation, binary verifier, and build ZIP
.\gradlew.bat test verifyPluginProjectConfiguration verifyPluginStructure verifyPlugin buildPlugin --no-watch-fs

# Sign & publish (requires CERTIFICATE_CHAIN / PRIVATE_KEY / PUBLISH_TOKEN env vars)
.\gradlew.bat signPlugin publishPlugin --no-watch-fs
```

Local installation from disk: **Settings | Plugins | ⚙ | Install Plugin from Disk...** -> `build/distributions/IntellijHexReviewer-1.1.0.zip`.

---

## License / 开源协议

Licensed under the [Apache License, Version 2.0](LICENSE).  
Any redistribution or derivative work (free or commercial) must comply with the license terms and retain the attribution in [NOTICE](NOTICE): **Originally developed by Yangyang Real**.
