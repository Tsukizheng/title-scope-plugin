# 原地区标题增强（[AM++](https://github.com/Zennmn/AM-plus-plus) 插件）

针对 **AM++ v1.7.5（Apple Music 7.1.0-1635 嵌入版，SDK v2）** 编写的 AM++ SDK v2 插件，用于在开启 **“歌曲名显示修正 -> 歌曲原地区”** 模式时，精细控制语言/标题修正范围，并解决专辑页、资料库歌曲页与资料库搜索中的修正与刷新问题。

---

## 核心功能（截至 v1.4.3）

1. **自定义原地区语言白名单**
   * 支持独立开关：`日语 (ja-JP)`、`韩语 (ko-KR)`、`中文 / 华语 (zh-Hans-CN)`、`欧美英文原名 (en-US)`、`其他非拉丁语系`（泰语、俄语、阿拉伯语、印地语等）。
   * **默认开启**：`日语 (ja-JP)` 与 `欧美英文原名 (en-US)`；**默认关闭**：韩语、中文、其他非拉丁语系。
   * **欧美英文原名还原（`en-US`）**：可将中文区翻译过的欧美艺人、曲目与专辑名（如“布兰妮·斯皮尔斯” → `Britney Spears`、“艾薇儿” → `Avril Lavigne`、“加州旅馆” → `Hotel California`、“彻夜狂欢舞林帖” → `Animal + Cannibal` 等）还原为英文原名，同时严格按 ISRC、流派与字符集保护中日韩歌曲，避免误伤日语/韩语/华语标题。
2. **触发条件与缓存过滤**
   * **仅修正罗马音 / 拉丁标题**：当原账号下标题已包含假名、汉字或谚文时跳过原地区查询，仅处理纯拉丁转写标题（对于开启 `en-US` 还原且无中日韩流派的欧美翻译内容，以及开启“还原日语中文译名”且命中日语上下文的纯汉字标题仍会自动放行）。
   * **还原日语中文译名**（默认开启，需同时开启 `日语 (ja-JP)`）：针对已被中文区翻译成纯汉字的日语曲目/专辑（如 `きのこ帝国` 专辑中的“停表错觉”“尤里卡”，或日语专辑中的“那个夏天”“汤婆婆”等），现已支持**全页面生效**（歌单、正在播放/播放页、搜索、主页、资料库、艺人页与专辑页），在非显式华语/韩语流派下放行原地区探测并收紧置信判定；同时自动过滤冲突的英文回退/缓存标题，优先用曲目 `JP` ISRC 查得的原版日文专辑名回填持久化。
   * **过滤已缓存的非白名单结果**：启动及配置变更时自动清理内存中的非白名单语言条目，并拦截 `isAcceptableOriginalAlias`，防止 SQLite 中此前缓存的韩语等非白名单别名继续显示。
3. **专辑页（`collection2` Compose 专辑页）曲目与底部推荐区块自动修正**
   * 监听 `BaseCollectionViewModel.setData` 与 `apply` 回调，点进专辑页后自动按 `ORIGINAL_FIRST` 触发曲目解析，并在曲目或流派/ISRC 确认语言后联动修正专辑头标题与艺人。
   * **底部区块自动修正**：适配 `MediaEntity.getViews()` 下的 `more-by-artist`、`you-might-also-like`、`other-versions`、`appears-on`、`related-videos`、`video-extras`、`audio-extras` 区块；同艺人区块继承当前专辑原地区语言，跨艺人推荐仅在命中已知艺人地区、显式 CJK/亚洲流派或欧美中文译名特征时触发解析，并同步更新“更多作品”区块标题。通过版本化列表刷新 `AlbumViewModel.getSortedViews()` 的 `MutableStateFlow`，避免无闪烁 Compose 合并吞掉更新。
   * **不中断在线目录流**：通过 `BaseCollectionViewModel.refreshState()` 轻量刷新曲目显示状态，不重置 `loadTrigger`，确保已添加到资料库的专辑在首次与多次进入时均完整加载并保留在线目录区块（专辑简介、Apple 数字母带、发行日期、版权信息、“显示完整专辑”与“音乐视频”）。
   * **跨版本 ID 别名桥接（`formerIds` / 曲目槽位继承）**：当资料库本地曲目（如早期发行 ID）与在线目录曲目（新版目录 ID）合并，或点击“显示完整专辑”触发目录曲目重新加载时，同步预填并持久化桥接原名别名与 `lookupIds`，避免已入库曲目停留在罗马音或回退。
4. **资料库列表与“最近添加”页面自动修正**
   * 统一覆盖 `LibraryDetailsPageFragment`（歌曲/专辑/艺人等）、`LibraryRecentlyAddedFragment`（资料库 → 最近添加）与 `LibraryFragment`（资料库主页最近添加网格），监听页面可见及 `SafeRecyclerView` 滚动/布局防抖事件（仅扫描当前屏幕可见子项，不挂载高频 getter Hook）。
   * 支持 `getCloudId()` 目录 ID 提取、过滤本地 `persistentId` 干扰，并在缺少艺人语言缓存时按专辑流派与启发式规则直接发起专辑原地区解析，通过 `ViewDataBinding` 即时重绑刷新行标题。
5. **资料库-艺人页按修正后艺人名重新排序与分组**
   * 基于 Android ICU `AlphabeticIndex` 与 `Collator` 按当前系统区域动态重排与分桶（如中文环境下 `Utada` → `宇多田ヒカル` 自动由 `U` 组移至 `Y` 组；纯假名与数字按原生习惯归入 `#` 组；日语环境下按五十音序），并同步刷新内联分组标题与右侧 `FastScroller` 快速索引栏。
   * 仅在列表空闲且防抖后执行增量重排，并通过结构化反射自动适配宿主数据源与分组模型，不依赖任何硬编码混淆类名；同时提供独立开关 `optimizeArtistSorting`（默认开启），关闭时自动恢复原生排序与分组。
6. **搜索修正后的资料库名称（反查合并）**
   * 持久化维护本地资料库 `raw <-> alias` 映射索引（`LibrarySearchIndex`）。
   * 在搜索页“资料库”与本地资料库筛选中输入**修正后的**日语原名、英文原名、艺人或专辑名时，自动反查对应的原账号名称并发起额外原生检索（`SVMediaLibraryNative.searchForPattern` / `MediaApiSearchSessionImpl`），合并去重后正常显示修正结果。

---

## 插件设置项

在 Apple Music → 设置 → **AM++ 模块设置** → **插件** → 点击本插件右侧设置图标，可随时调整：

* **原地区修正语言范围**：`日语 (ja-JP)`、`韩语 (ko-KR)`、`中文 / 华语 (zh-Hans-CN)`、`欧美英文原名 (en-US)`、`其他非拉丁语系`
* **触发条件与缓存过滤**：`仅修正罗马音 / 拉丁标题`、`还原日语中文译名`、`过滤已缓存的非白名单结果`
* **页面自动修正优化**：`优化原地区模式下专辑页自动修正`、`优化资料库列表与最近添加自动修正`、`按修正后艺人名重新排序与分组`、`支持搜索修正后的资料库名称`

页面底部会实时显示宿主版本（含 SDK 版本）、桥接状态、各类 Hook 挂载数量，以及拦截次数、专辑/资料库触发次数与搜索索引统计。

---

## 打包生成插件 ZIP

### 方式一：GitHub Actions 云端打包（免本地下载 Android SDK）

1. 将 `title-scope-plugin` 根目录推送至 GitHub 仓库（仓库内已包含 `.github/workflows/build.yml`、`gradlew`、`lib/` 等）。
2. 打开 GitHub 仓库的 **Actions** 标签页，等待 `Build AM++ Title Scope Plugin` 工作流运行完成（也可点击 **Run workflow** 手动触发）。
3. 在工作流运行结果底部的 **Artifacts** 中下载 `title-scope-plugin`，解压外层 GitHub Artifact 压缩包后得到插件 ZIP（内含根目录 `plugin.json` 与 `code.jar`），即可直接在 AM++ 中导入。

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
3. 启用本插件，彻底强行停止并重新打开 Apple Music 即可生效。

---

## 原理与兼容说明

* 基于 **AM++ SDK v2**（`formatVersion: 2`, `apiVersion: 2`），采用 **低频边界链式拦截（`PluginHooks.intercept`、`PRIORITY_HIGH`）/ 只读观察（`observe`）+ 原生视图防抖扫描** 架构（不 Hook 高频 UI getter，不阻断 AM++ 内部状态机，且下游异常原样传播）：
  * `AppleInternalCatalogResolver$Companion`：`storefrontForOriginalLanguage`、`isAcceptableOriginalAlias`、`languageTagsForOriginalMetadata`、`isConfidentOriginalSongAlias`（语言白名单、缓存过滤与欧美英文置信判定）
  * `AppleOriginalMetadataPolicy`：`shouldProbeCjkOriginalMetadata`（纯拉丁/罗马音标题与欧美候选过滤）
  * `AppleLibrarySurfaceHooks` / `AppleInAppMetadataResolutionCoordinator` / `AppleInAppMetadataRegistrationCoordinator`：一次性自关闭 `observe`，仅用于捕获 `HleMetadataSurfaceBridge`
  * `AppleMetadataOverrideApplicationCoordinator.apply(8)`：链式拦截（`intercept`），拦截冲突的 `en-US` 缓存与 `ja-JP` 英文回退标题并驱动专辑页、底部区块与资料库列表增量重绘、通知艺人动态重排与记录搜索索引；同时拦截 `rememberOriginalLanguageForArtist` 防止欧美发行专辑覆盖已确认的日区/非英语艺人地区语言
  * `com.apple.android.music.collection2.viewmodel.BaseCollectionViewModel` / `AlbumViewModel`：`setData` / `onCleared` + `refreshState()` / `publishHeader()` / `getSortedViews()`（同步预应用缓存、跨版本 ID/`formerIds` 桥接、底部推荐区块修正与在线目录完整保留）
  * `com.apple.android.music.library.fragments.LibraryDetailsPageFragment` / `LibraryRecentlyAddedFragment` / `LibraryFragment`：`onResume` / `onDestroyView`（资料库主页、最近添加及列表可见行防抖扫描、`getCloudId()` 目录 ID 提取、异步 SQLite 缓存恢复与 `ViewDataBinding` 重绑）
  * `com.apple.android.music.library2.LibraryMainContentEpoxyController` / `Typed5EpoxyController`：只读观察 `buildModels(5)`，针对资料库主页最近添加网格预应用内存缓存、异步恢复 SQLite（`V2:ALBUM:` / `V2:ARTIST:`）与触发原地区解析，并通过 `setData(5)` 安全触发 Epoxy 局部重建
  * `com.apple.android.music.library3.LibraryComposeContentFragment`：只读观察 `PageContent(2)`，绕过宿主 `MAX_VISIBLE_RESOLUTION_IDS = 12` 的冷启动截断限制，对“最近添加”全量可见及待滚动项执行内存缓存预填、异步 SQLite 恢复（`V2:ALBUM:` / `V2:ARTIST:`）与流派原地区解析，并通过 AM++ `refreshComposeStates` 触发 Compose 网格局部刷新
  * `com.apple.android.music.profiles2.GenericProfileViewModel` / `BaseProfileEpoxyController` / `com.apple.android.music.room2.PathRoomViewModel`：只读观察 `setUiState(1)`、`onCleared()`、`buildModels(3)` 与 `prepareEntities(1)`，递归遍历 `canvas` 嵌套区块与扁平 `views`/`relationships`，覆盖艺人页热门歌曲、专辑、单曲/EP、现场、合辑、精选、音乐视频与相似艺人，以及“查看全部”列表页；通过同艺人原地区语言联动与 AM++ `publishPresentation` / `refreshComposeProfiles` 实现原地无闪烁刷新
  * `com.apple.android.music.library.LibraryDetailsViewModel`：结构化 Hook `createDataSource` 与底层分组/条目数据源（零硬编码混淆类名），按修正后艺人名动态重排并同步更新内联分组头与 `FastScroller`
  * `SVMediaLibrary$SVMediaLibraryNative.searchForPattern` 与 `MediaApiSearchSessionImpl$Companion.transformSearchResultsToMediaApi`（资料库修正名称反查与结果合并）
* 所有回调均具备 `try/catch` 隔离与空安全降级处理；核心策略 Hook 全部缺失时将抛出 `PluginUnsupportedException`，在部分仅匹配 `7.1.0-1635` 混淆签名的接口不匹配时将自动跳过对应子优化，不会影响宿主正常运行。

---

## 版本更新记录

* **v1.4.3**：① **还原日语中文译名扩展至全页面生效**：放宽非显式华语/韩语流派的纯汉字目录身份探测并收紧置信判定，现已覆盖歌单、正在播放/播放页、搜索、主页、资料库、艺人页与专辑页；② **拦截并清理冲突的英文缓存与回退标题**：修复吉卜力等国际版日区专辑在中文区误变为英文译名的问题，自动拦截并清理 SQLite/内存中已知非英语艺人与专辑的冲突 `en-US` 别名（含旧版带语言前缀键）及 `ja-JP` 纯拉丁回退别名，并从曲目 `JP` ISRC 解析结果回填持久化原版日文专辑名并即时刷新专辑头；③ **保护艺人原地区语言**：拦截 `rememberOriginalLanguageForArtist` 与艺人语言关联写入，防止单张欧美发行专辑将已确认的日区/非英语艺人（如久石譲）覆盖为 `en-US`。
* **v1.4.2**：① 新增**还原日语中文译名**开关（默认开启，需同时开启日语白名单），在命中日语上下文（艺人/专辑含假名、已知日语艺人、`JP` 前缀 ISRC 或日系/动漫流派）时放行纯汉字日语译名（如「停表错觉」「那个夏天」「汤婆婆」等）的原地区还原，同时避免误伤华语歌曲；② 修复插件设置页顶栏折叠与内容穿透重叠问题（优先接入 AM++ 内置 `androidx.core.widget.NestedScrollView` 联动 `MiuixScrollBehavior` 与渐进毛玻璃顶栏，并开启容器裁剪防止内容覆盖状态栏与标题，保留 `PluginSettingsScrollBridge` 回退兼容）；③ 插件更名为**原地区标题增强**（保留原插件 ID `dev.amenhancer.plugin.titlescope`，支持无缝覆盖升级）。
* **v1.4.1**：① 新增**艺人页与“查看全部”页面自动修正**（适配 Apple Music 7.1.0-1635 `GenericProfileViewModel` 的 `canvas` 嵌套区块、`PathRoomViewModel` 与旧版 `BaseProfileEpoxyController`，覆盖热门歌曲、专辑、单曲/EP、现场、合辑、精选、音乐视频与相似艺人，支持同艺人原地区语言联动与 Compose 原地刷新）；② 完善**资料库主页“最近添加”网格**适配（同时覆盖 `library2` Epoxy 与 `library3` Compose `LibraryComposeContentFragment`，绕过宿主冷启动 12 项截断限制，修正 V2 缓存键 `V2:ALBUM:` / `V2:ARTIST:` 并实现冷启动 SQLite 缓存恢复）。
* **v1.4.0**：适配 **AM++ v1.7.5（Apple Music 7.1.0-1635 嵌入版，SDK v2）**，新增三项核心增强：① **资料库“最近添加”与资料库主页最近添加网格自动修正**（支持 `getCloudId()` 目录 ID 提取与专辑流派原地区直查）；② **专辑页底部区块自动修正**（覆盖 `more-by-artist`、`you-might-also-like`、`other-versions`、`appears-on`、`related-videos`、`video-extras`、`audio-extras`，同步更新“更多作品”标题并通过版本化 `sortedViews` 触发 Compose 刷新）；③ **资料库-艺人页按修正后艺人名重新排序与首字母分组**（基于 ICU `AlphabeticIndex` / `Collator` 与结构化数据源适配，联动更新分组头与右侧 `FastScroller` 索引栏，新增 `optimizeArtistSorting` 开关）。
* **v1.3.0**：升级至 **AM++ SDK v2**（`formatVersion: 2`、`apiVersion: 2`，需配合 AM++ v1.7.4+ 使用），适配 **AM++ v1.7.5（Apple Music 7.1.0-1635 嵌入版）**。将 5 个低频策略 Hook 迁移至 SDK v2 链式拦截（`PluginHooks.intercept`，`PRIORITY_HIGH`，严格遵循单次 `proceed()` 与异常透传）；核心目标缺失时主动抛出 `PluginUnsupportedException`；修复 `AmppReflect` 误匹配 Kotlin `$lambda$` 辅助方法的问题；适配 `AppleMusicProviderRuntime.getMainHandler()` 与 `LibraryDetailsPageFragment` 字段类型查找；优化设置页在平板侧边导航栏与分屏窗口下的自适应宽度测量，并在运行状态中显示 SDK 版本。
* **v1.2.11**：重构插件设置页面 UI 以完整匹配 AM++ 本体 Miuix（HyperOS）设计风格：支持透明背景无缝继承宿主 `MiuixTheme.colorScheme.surface` 浅/深色主题，采用 16dp 圆角 `Card` 分组卡片、Miuix `SmallTitle` 章节标题、全行水波纹按压反馈、自定义 HyperOS 风格平滑动画开关，以及结构化“运行状态”诊断卡片。
* **v1.2.10**：修复已入库专辑点击“显示完整专辑”后已入库曲目未自动修正（需点击播放才修正）的问题：防止资料库预写入/同步预应用将已修正标题污染至 AM++ `accountMetadataValues` 而触发原地区查询自拦截，补齐 `librarySurfaceHooks.entityMediaId` / `attributeBindingMediaId` 跨 ID 关联与 `AppleOriginalMetadataCache` 内存缓存命中，增加过期异步发射过滤与已修正槽位安全继承。
* **v1.2.9**：修复已入库专辑首次进入缺少“显示完整专辑”/音乐视频等在线目录区块的问题（改用 `BaseCollectionViewModel.refreshState()`，避免中断 `loadDataFromRepo()`）；修复二次进入专辑时因资料库与目录曲目 ID 切换（`formerIds`）导致曲名回退为罗马音的问题。
* **v1.2.8**：新增资料库搜索反查合并（`LibrarySearchIndex` + 搜索 Hook），支持直接用修正后的歌名/艺人/专辑名搜索本地资料库；支持资料库索引持久化与即时更新。
* **v1.2.7**：增强欧美英文原名还原（支持中文译名歌曲与专辑页头部联动，如 `加州旅馆` → `Hotel California`），并补齐专辑语言推断与直接专辑头查询。
* **v1.2.6**：完善欧美英文艺人还原（`en-US` 白名单与置信度过滤）及曲目向专辑头传播逻辑。
* **v1.2.5**：新增 `资料库-歌曲（含已下载歌曲）` 列表页自动修正、目录 ID 提取与 `ViewDataBinding` 即时重绑。
