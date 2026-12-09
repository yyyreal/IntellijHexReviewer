# Version Management & Naming Specification / 版本号管理与命名规范

Project **Modern Hex Editor (`com.hexreviewer.hexeditor`)** strictly follows **Semantic Versioning 2.0.0 (SemVer)** and **Keep a Changelog**.

---

## 1. Version Format / 版本号格式

```text
MAJOR.MINOR.PATCH[-PRERELEASE]
```

Examples / 示例:
- Stable releases / 正式发布版本: `1.0.0`, `1.0.1`, `1.1.0`, `2.0.0`
- Pre-release / EAP builds / 预览与内测版本: `1.1.0-alpha.1`, `1.1.0-beta.2`, `1.1.0-rc.1`

### Increment Rules / 版本号递增规则

| Segment | When to Increment / 递增时机 | Examples / 示例 |
| :--- | :--- | :--- |
| **MAJOR (`X.0.0`)** | Breaking changes to settings schema, persistent bookmark XML structure, minimum supported IDE (`pluginSinceBuild`) incompatibly raised, or major architectural rewrites. / 不兼容的配置或数据格式变更、大幅提高最低兼容 IDE 基线或重大架构重构。 | `1.3.2` → `2.0.0` |
| **MINOR (`X.Y.0`)** | Backward-compatible new features (e.g., new binary structure parser, new export format, new UI panel capabilities, new localization). / 向下兼容的新功能新增（如新增文件结构解析器、导出格式、面板功能或语言支持）。 | `1.0.0` → `1.1.0` |
| **PATCH (`X.Y.Z`)** | Backward-compatible bug fixes, UI alignment/font/theme fixes, crash/undo fixes, performance tuning, translation polish. / 向下兼容的 Bug 修复、UI 与字体显示修复、崩溃/撤销异常修复、性能优化或文案润色。 | `1.0.0` → `1.0.1` |
| **`-alpha.N` / `-beta.N` / `-rc.N`** | Pre-release verification builds uploaded to JetBrains Marketplace `alpha` / `eap` channels before promoting to stable `default` channel. / 正式上架前用于 EAP / 预览通道验证的预发布构建。 | `1.1.0-rc.1` → `1.1.0` |

---

## 2. Single Source of Truth & Sync Checklist / 单一版本源与发版检查清单

Every version bump **must** follow this sequence:

1. **Update version** in `gradle.properties`:
   ```properties
   pluginVersion = X.Y.Z
   ```
   (`build.gradle.kts` automatically patches `<version>` in `plugin.xml` and names the distribution ZIP `IntellijHexReviewer-X.Y.Z.zip`.)
2. **Update `CHANGELOG.md`**:
   - Add a `## [X.Y.Z] - YYYY-MM-DD` section at the top (under `## [Unreleased]`).
   - `build.gradle.kts` automatically extracts the matching section from `CHANGELOG.md` into `plugin.xml`'s `<change-notes>` for JetBrains Marketplace.
3. **Update `README.md`** if installation ZIP version or feature highlights changed.
4. **Run full verification & packaging**:
   ```powershell
   .\gradlew.bat test verifyPluginProjectConfiguration verifyPluginStructure verifyPlugin buildPlugin --no-watch-fs
   ```
5. **Commit & Tag in Git**:
   - Use Conventional Commits (`feat:`, `fix:`, `docs:`, `chore(release):`).
   - Tag every release cleanly:
     ```bash
     git add -A
     git commit -m "chore(release): vX.Y.Z"
     git tag -a vX.Y.Z -m "Release vX.Y.Z"
     ```
