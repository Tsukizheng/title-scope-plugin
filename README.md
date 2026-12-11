# 歌曲名修正范围与专辑优化（AM++ 插件）

针对 **AM++ v1.7.3（Apple Music 7.1.0-1629 嵌入版）** 编写的 AM++ SDK v1 插件，用于在开启 **“歌曲名显示修正 -> 歌曲原地区”** 模式时：

1. **自定义歌曲修正范围**
   * **语言白名单**：可单独开关 `日语 (ja-JP)`、`韩语 (ko-KR)`、`中文/华语 (zh-Hans-CN)` 及 `其他非拉丁语系`（默认：**仅开启日语**，关闭韩语/中文/其他）。
   * **仅修正罗马音 / 拉丁标题**：若当前账号地区下曲目标题已经包含假名、汉字或谚文，则跳过原地区请求，只处理纯拉丁转写标题。
   * **过滤已缓存的旧结果**：拦截 `selectEffectiveMetadataAlias` 输出，即使此前已在 SQLite 缓存过韩语等非白名单语言别名，也不会显示。
2. **优化原地区模式下专辑页自动修正（`collection2` Compose 专辑页）**
   * 在进入 `BaseCollectionViewModel.setData` 时异步收集曲目 ID，直接通过 `ORIGINAL_FIRST` 模式触发解析。
   * 当任意曲目解析确认原地区语言后，联动触发专辑头标题（`ALBUM`）的原地区解析。
   * 写入 `MediaEntity` / `Attributes` 后主动刷新 `tracks` 数组引用并调用 `refreshData()` / `publishHeader()`，确保首次进入专辑页即可即时重绘，无需等待播放或二次进入。
3. **优化资料库-歌曲（含已下载歌曲）列表页自动修正**
   * 监听 `LibraryDetailsPageFragment` 的页面可见与 `SafeRecyclerView` 滚动/布局稳定事件（防抖触发、仅扫描当前屏幕可见子项，不挂载任何高频 getter Hook，保障 60fps 流畅滚动）。
   * 自动补全曲目目录 ID 注册、以 `VISIBLE + ORIGINAL_FIRST` 触发当前可见曲目的原地区解析，并通过 7.1.0-1629 适配的 `ViewDataBinding` 重绑通路即时刷新行显示。

---

## 打包生成插件 ZIP

### 方式一：GitHub Actions 云端打包（免本地下载 Android SDK）

1. 将 `title-scope-plugin` **文件夹内的全部内容**作为根目录提交并推送到你的 GitHub 仓库（确保包含 `.github/workflows/build.yml`、`gradlew`、`lib/` 等）：
   ```powershell
   cd d:\Projects\am++\title-scope-plugin
   git init
   git add .
   git commit -m "init title-scope-plugin"
   git branch -M main
   git remote add origin https://github.com/你的用户名/你的仓库名.git
   git push -u origin main
   ```
2. 打开 GitHub 仓库的 **Actions** 标签页，等待 `Build AM++ Title Scope Plugin` 工作流运行完成（也可点击 **Run workflow** 手动触发）。
3. 在工作流运行结果底部的 **Artifacts** 中下载 `title-scope-plugin`，下载得到的 `title-scope-plugin.zip` 根目录已直接包含 `plugin.json` 与 `code.jar`，**无需解压**，可直接在 AM++ 中导入。

### 方式二：本地打包

> 前提：本机已安装 JDK 17+ 与 Android SDK（包含 `platforms/android-33..37/android.jar` 与 `build-tools/*/lib/d8.jar`）。

在 `d:\Projects\am++\title-scope-plugin\` 目录下执行：

```powershell
.\gradlew.bat clean pluginZip -PandroidSdk="C:\Users\你的用户名\AppData\Local\Android\Sdk"
```

输出文件：`build\dist\title-scope-plugin.zip`。

---

## 导入到 Apple Music 嵌入版

1. 在 AM++ 中确保已开启：**歌曲名显示修正** → 模式选择 **歌曲原地区**。
2. 打开 Apple Music → 设置 → **AM++ 模块设置** → **插件** → **导入 ZIP**，选择 `title-scope-plugin.zip`。
3. 开启 **下次启动启用**，彻底强行停止并重新打开 Apple Music。
4. 可随时进入该插件的 **设置** 子页调整语言白名单、罗马音开关与专辑页优化开关。

---

## 原理与兼容说明

* 本插件利用 AM++ 插件运行时继承宿主/模块类加载器的特性，采用**仅低频边界 Hook / 观察 + 原生视图防抖监听**的零卡顿架构（不 Hook 高频 UI getter，不阻断 AM++ 内部状态机）：
  * `AppleInternalCatalogResolver$Companion`: `storefrontForOriginalLanguage`、`isAcceptableOriginalAlias`、`languageTagsForOriginalMetadata`（语言白名单与缓存/艺人过滤）
  * `AppleOriginalMetadataPolicy`: `shouldProbeCjkOriginalMetadata`（仅修正拉丁/罗马音标题过滤）
  * `AppleLibrarySurfaceHooks` / `AppleInAppMetadataResolutionCoordinator` / `AppleInAppMetadataRegistrationCoordinator`: 一次性自关闭 `observe`，仅用于捕获 `HleMetadataSurfaceBridge`
  * `AppleMetadataOverrideApplicationCoordinator.apply(8)`: 只读 `observe`，在专辑或资料库可见曲目完成原地区解析后触发轻量防抖刷新
  * `com.apple.android.music.collection2.viewmodel.BaseCollectionViewModel`: `setData` / `onCleared`（7.1.0 Compose 专辑页自动修正与首进即时重绘）
  * `com.apple.android.music.library.fragments.LibraryDetailsPageFragment`: `onResume` / `onDestroyView`（7.1.0 资料库-歌曲等列表页可见行自动修正与 `ViewDataBinding` 即时重绑）
* 所有回调均做好 `try/catch` 隔离与空安全处理，若后续 AM++ 或 Apple Music 升级导致个别内部类名变动，会记录日志并安全退化，不会导致宿主崩溃。
