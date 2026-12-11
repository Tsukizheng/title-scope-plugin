# 歌曲名修正范围与专辑优化（AM++ 插件）

针对 **AM++ v1.7.3（Apple Music 7.1.0-1629 嵌入版）** 编写的 AM++ SDK v1 插件，用于在开启 **“歌曲名显示修正 -> 歌曲原地区”** 模式时：

1. **自定义歌曲修正范围**
   * **语言白名单**：可单独开关 `日语 (ja-JP)`、`韩语 (ko-KR)`、`中文/华语 (zh-Hans-CN)` 及 `其他非拉丁语系`（默认：**仅开启日语**，关闭韩语/中文/其他）。
   * **仅修正罗马音 / 拉丁标题**：若当前账号地区下曲目标题已经包含假名、汉字或谚文，则跳过原地区请求，只处理纯拉丁转写标题。
   * **过滤已缓存的旧结果**：拦截 `selectEffectiveMetadataAlias` 输出，即使此前已在 SQLite 缓存过韩语等非白名单语言别名，也不会显示。
2. **优化原地区模式下专辑页自动修正**
   * 放宽 `shouldResolveMetadataFromGetter` 对 `ACTIVE_PAGE`（及专辑页活跃时 `BACKGROUND`）的限制。
   * 在专辑页活跃期间保证 `shouldRefreshInAppSurface` 放行，使异步解析完成后的歌名即时重绑刷新到专辑列表中，而无需等待点击播放。
   * 在专辑页内若发生 `BACKGROUND` 优先级调度，自动提升为 `ACTIVE_PAGE`。
   * 观察专辑页内曲目解析结果：当专辑中任意曲目确认了允许的原地区语言时，自动触发对应专辑头（`ALBUM`）的原地区解析。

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

* 本插件利用 AM++ 插件运行时继承宿主/模块类加载器的特性，对 AM++ 内部以下非独占方法进行 Hook / 观察：
  * `AppleInternalCatalogResolver$Companion`: `languageTagsForOriginalMetadata`、`knownLanguageTagsForGenre`、`languageTagsForIsrc`、`languageTagsForGenre`
  * `AppleOriginalMetadataPolicy`: `shouldProbeCjkOriginalMetadata`、`shouldResolveCjkOriginalMetadata`
  * `AppleMetadataResolutionEngine`: `selectEffectiveMetadataAlias`
  * `AppleMetadataPoliciesKt`: `shouldResolveMetadataFromGetter`、`shouldRefreshInAppSurface`
  * `AppleInAppMetadataResolutionCoordinator`: `schedule`
  * `AppleCollectionSurfaceHooks`: `schedulePageMetadataResolution`
  * `AppleMetadataOverrideApplicationCoordinator`: `apply`
  * `com.apple.android.music.collection.mediaapi.controller.AlbumPageController`: `onAttachedToRecyclerView`、`onDetachedFromRecyclerView`
* 所有回调均做好 `try/catch` 隔离与空安全处理，若后续 AM++ 或 Apple Music 升级导致个别内部类名变动，会记录日志并安全退化，不会导致宿主崩溃。
