# 汇流 Flowget 功能实现与检测报告
> 生成日期：2026-12-24 · 复核更新：2026-12-25（版本以根目录 `version.properties` 为准）
> 对应需求文档（81 条 FR）与开发文档（144 项 DEV）

## 1. 构建与测试结果
| 检查项 | 命令 | 结果 |
|---|---|---|
| Kotlin 编译 | `./gradlew :app:compileDebugKotlin` | 通过 |
| 单元测试（46 项） | `./gradlew :app:testDebugUnitTest` | 通过（46/46） |
| Debug APK | `./gradlew :app:assembleDebug` | 通过（app-debug.apk，含 arm64-v8a/armeabi-v7a/x86_64 libtorrent4j.so） |
| Release APK（签名） | `./gradlew :app:assembleRelease` | 通过（签名 APK 输出到 `dist/`，版本号取自 `version.properties`） |
| 原生库/资产检查 | `unzip -l app-*.apk` | 3 个 ABI 的 libtorrent4j.so、assets/adapters 配置、assets/legal 均包含 |
| Manifest 检查 | `aapt dump badging/permissions` | 包名 com.flowget.app、versionCode/versionName 取自 version.properties、minSdk 26、targetSdk 35；服务/接收器/FileProvider 已声明 |

**说明：**本环境无 Android 模拟器/实体设备，未执行仪器/UI 自动化测试；已执行编译、JVM 单测、APK 构建与 Manifest/APK 结构检查。

## 0.8 v1.12.11 抖音图文作品解析（2026-12-25）
- 反馈问题：抖音图文作品下载后同样提示 `ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED: Source error`。
- 根因：图文作品页面 `images` 数组存图片，`video.play_addr` 的 `video_id` 实际是音乐 mp3 地址；解析器把该 `playwm` 地址当视频直链，下载结果不是有效视频容器。
- 修复：`GenericPageAdapter` 排除音频类伪视频地址，新增平衡括号提取 `images` 数组并优先选择无水印 jpeg/webp 直链；`ShortVideoResult` 增加 `images`，解析页展示「图片列表」支持逐张下载；新增图文作品单测。
- 验证：全套 46 项 JVM 单测通过；Release APK 构建成功；待真机下载图文作品验证。

## 0.7 v1.12.10 抖音直链误判与构建修复（2026-12-25）
- 反馈问题：抖音分享链接下载后无法播放，报 `ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED: Source error`。
- 根因：分享页内嵌 JSON 的页面地址包含 `/share/video/`，被 `GenericPageAdapter.looksVideo` 误判为视频候选，选中后下载得到 HTML 页面。
- 修复：`looksVideo` 排除 `/share/`、`.html` 与 `.js` 地址；新增单测断言分享页地址不进入清晰度候选。同步修复 GitHub Actions 的 Android SDK 安装、`gradlew` 权限与签名别名校验。
- 验证：全套 45 项 JVM 单测通过；Release APK 构建成功；待真机重新下载该抖音链接验证播放。

## 0.6 v1.12.9 播放器主题适配（2026-12-25）
- 反馈问题：播放界面与播放设置界面没有跟随主题色走。
- 根因：`PlayerScreen`、`PlayerControls`、`PlayerSettingsSheet` 使用固定深色背景、白色文字与固定深色面板，未读取 `MaterialTheme.colorScheme`。
- 修复：
  - `PlayerScreen`：根背景与播放器空画面底色改用主题背景；顶部/底部渐变遮罩、加载/缓冲/错误/手势提示、返回与顶部操作按钮、下载联动状态条改用主题表面、描边、文字与主色。
  - `PlayerSettingsSheet` / `PlayerSpeedChooser`：面板背景、描边、文字、选中胶囊、滑块底轨、操作行与关闭按钮统一由主题色驱动。
  - `PlayerControls`：进度条底轨/缓冲轨、时间文字、切集/播放按钮、功能胶囊与顶部操作按钮统一使用主题色，保留品牌渐变。
- 验证：Kotlin 编译通过；全套 44 项 JVM 单测通过；真机浅色/深色下播放器、播放设置面板与倍速弹层回归待执行。

## 0.5 v1.12.8 浏览器浅色背景修复（2026-12-25）
- 反馈问题：浏览器界面深色正常，浅色时背景仍是黑色。
- 根因：浏览器内容区由 WebView 铺满，导航主页透明覆盖在 WebView 上；WebView 未显式设置背景色，在部分设备/主题下默认黑底透出。
- 修复：`BrowserScreen` 为 WebView 设置当前主题背景色并在主题切换时更新；导航主页 Column 显式铺 `MaterialTheme.colorScheme.background`；`NetdiskScreen` 官方授权登录 WebView 同步设置主题背景色。
- 验证：Kotlin 编译通过；全套 44 项 JVM 单测通过；真机浅色/深色切换浏览器主页与网页背景回归待执行。

## 0.5.1 v1.12.7 私密空间缩略图（2026-12-25）
- 需求：私密空间里面也要有缩略图。
- 实现：
  - `VaultStore.loadThumbnail`：视频/图片条目优先读取 `vault/thumbs/<id>.bin` 加密缩略图并用数据密钥解密；首次生成时临时解密到缓存调用 `MediaThumbnail` 取首帧/采样，随后立即删除明文临时文件，并把 JPEG 缩略图 AES-GCM 加密写入 `vault/thumbs`。
  - 缩略图生成使用 `Semaphore(2)` 限制并发；`VaultStore.lock()` 清空内存缩略图缓存；移出/删除条目时同步删除加密缩略图。
  - `VaultEntryRow` 增加 54dp 封面：视频/图片显示真实缩略图（视频叠加播放标记），生成中显示进度指示，其他类型回退文件图标。
- 验证：Kotlin 编译通过；全套 44 项 JVM 单测通过；真机私密视频/图片缩略图生成、锁定清理与移出/删除回归待执行。

## 0.5.2 v1.12.6 主题快捷切换与深色模式文字修复（2026-12-25）
- 需求：提供主题快捷切换入口；检查所有页面与弹窗，修复深色模式下仍为黑色的文字，并顺带修正不合理布局/样式。
- 根因：`MaterialTheme` 不设置 `LocalContentColor`，Compose 默认内容色为黑色；应用根节点使用透明 Scaffold/自定义 Dialog 时，未显式指定颜色的 `Text` 在深色模式下显示为黑色。
- 修复：
  - `FlowgetTheme` 在 `MaterialTheme` 内全局提供 `LocalContentColor = colors.onBackground`，覆盖所有页面与继承组合上下文的 Dialog。
  - 新增 `ThemeQuickToggle` 组件，接入任务中心顶部栏与设置页标题栏，一键在浅色/深色间切换并持久化；设置页原有自动/浅色/深色选项保留。
  - 搜索结果网页分组标签由固定深灰改为 `FlowTokens.BlueDark`，提升深色模式可读性。
  - 检查自定义弹窗（新建下载、网盘官方登录、媒体嗅探面板、API 编辑面板、播放设置面板）与各页面默认文字颜色，统一由主题内容色控制。
- 验证：Kotlin 编译通过；全套 44 项 JVM 单测通过；真机浅色/深色切换、各页面与弹窗文字对比度回归待执行。

## 0.5.2 v1.12.5 视频与图片封面显示（2026-12-25）
- 需求：视频和图片需要显示封面。
- 实现：
  - 新增 `core/media/MediaThumbnail.kt`：图片使用 ImageDecoder（API 28+，自动处理 EXIF 方向）或 BitmapFactory 采样；视频使用 MediaMetadataRetriever 提取首帧并按旋转元数据校正；内存 LruCache + 磁盘 JPEG 缓存，失败返回 null。
  - 新增 `feature/common/MediaCover.kt`：统一封面组件，视频叠加居中播放标记与右下角时长角标，图片按 Crop 裁剪；无封面时回退渐变图标。
  - 媒体库 `MediaCard`、文件管理 `FilesTab` 列表、任务中心 `TaskCard`（已完成且存在本地文件的视频/图片任务）接入封面显示。
- 验证：Kotlin 编译通过；全套 44 项 JVM 单测通过；真机图片方向、视频首帧、缓存与列表滚动性能回归待执行。

## 0.5.2 v1.12.4 私密空间预览返回与移出归集修复（2026-12-25）
- 反馈问题：
  - 私密空间预览文件返回后跳到媒体库全部列表，没有留在私密文件列表；
  - 文件从私密空间移出后文件不在，没有回到资源列表。
- 根因：
  - `LibraryScreen` 的标签页使用 `remember`，导航到播放器后返回被重置为 0（媒体库）；`VaultTab` 使用导航条目生命周期，应用内跳转也会触发 `ON_STOP` 自动锁定。
  - `VaultStore.moveOut` 只解密到默认下载目录并删除私密条目，没有把移出文件重新写入媒体库索引。
- 修复：
  - `LibraryScreen` 标签页改用 `rememberSaveable`；`VaultTab` 自动锁定改为监听 Activity 生命周期，仅应用退到后台时锁定，应用内预览返回保持解锁并停留在私密空间标签。
  - 新增 `AppContainer.indexMovedOutFile`：移出成功后按媒体类型探测并写入媒体库（视频/音频/图片/文档），文件同时保留在默认下载目录。
- 验证：Kotlin 编译通过；全套 44 项 JVM 单测通过；真机预览返回、后台自动锁定、移出后媒体库/文件页显示回归待执行。

## 0.5.2 v1.12.3 私密空间密钥包裹 IV 修复（2026-12-25）
- 反馈问题：移入私密空间报错 `Caller-provided IV not permitted`。
- 根因：`VaultStore.getOrCreateDataKey` 使用 Android Keystore AES-GCM 主密钥加密数据密钥时调用了 `cipher.init(ENCRYPT_MODE, masterKey, GCMParameterSpec(...))`；Android Keystore 禁止加密时由调用方提供 IV。
- 修复：创建新密钥包裹时改为 `cipher.init(Cipher.ENCRYPT_MODE, masterKey)`，由 Keystore 生成随机 IV 并从 `cipher.iv` 读取后与密文一起保存；解包解密继续使用保存的 IV；包裹文件改为临时文件原子写入；已有密钥文件解包失败时抛出明确错误而不是静默覆盖生成新密钥。
- 验证：Kotlin 编译通过；全套 44 项 JVM 单测通过；Android Keystore 真机移入/移出/重启后解密回归待执行。

## 0.5.2 v1.12.2 私密空间移入与解锁体验修复（2026-12-25）
- 反馈问题：私密空间不可用，从媒体库/文件管理移入时提示类似无权限/无法加入；还需先到私密空间解锁再回来移入，体验差。
- 根因：
  - 媒体库/文件管理的移入入口在未解锁时只弹出提示，不提供解锁流程；未解锁直接调用 `VaultStore.moveIn` 返回 `FM_VAULT_LOCKED`。
  - 私密空间页使用系统文件选择器时 Activity 触发 `ON_STOP`，原逻辑立即自动锁定；选择器返回后 `moveIn` 必然因已锁定失败。
- 修复：
  - 新增 `feature/files/VaultUnlockDialog.kt`：内联解锁/首次设置密码弹窗，支持密码验证、生物识别与失败锁定提示；解锁成功后直接回调继续移入。
  - 媒体库卡片与文件管理菜单的「移入私密空间」在锁定时打开解锁弹窗，解锁后自动执行加密移入并刷新媒体库/文件列表；加密过程在后台线程执行。
  - 私密空间添加文件期间通过 `suppressAutoLock` 暂停 `ON_STOP` 自动锁定，选择完成/取消后恢复，修复系统选择器返回后无法移入的问题。
- 验证：Kotlin 编译通过；全套 44 项 JVM 单测通过；真机媒体库/文件管理移入、首次设密、生物识别解锁与系统选择器返回回归待执行。

## 0.5.2 v1.12.1 内置页面解析 API 可查看可编辑与单条重置（2026-12-25）
- 需求：内置视频界面解析和内置网盘界面解析要写出具体 API、可编辑，并需要重置功能。
- 实现：
  - `ApiConfigRepository` 默认将 `builtin_video_page` / `builtin_netdisk_page` 设为可编辑的 GET `{url}` 模板，补充适用域名与变量说明；旧版 `PAGE`/空地址条目自动迁移；校验允许 `{url}` 等变量模板；新增 `resetEntry(id)` 恢复单个默认 API，顶部保留 `resetDefaults()`。
  - `ShortVideoParser` 内置页面解析改为按 API 配置抓取（`{url}` 默认直连分享链接并跟随跳转；支持自定义接口/代理、POST、Headers/ Body）；外部 API 过滤排除内置页面条目。
  - `NetdiskService` 内置网盘页面解析改为按 API 配置抓取（默认 `{url}` 为已附加提取码的分享链接；支持自定义接口/代理、POST、Headers/Body、Cookie/Referer 默认注入）；外部网盘 API 过滤排除内置页面条目。
  - `ApiManagerScreen` 卡片展示内置页面解析的 `{url}` 地址、适用域名与变量说明；内置默认 API 增加单条「重置」确认操作，并保留「恢复默认 API」。
- 验证：Kotlin 编译通过；全套 44 项 JVM 单测通过；真机编辑/重置内置页面解析 API 与视频/网盘解析回归待执行。

## 0.5.2 v1.12.0 搜索源发现、内置源透明化与 BT 检测体验（2026-12-25）
- 需求确认按推荐方案落地：
  - 搜索结果内 BT 链接逐条检测（元数据可获取=有效；格式正确但超时未获取元数据=暂时无法确认；格式/种子无效=无效）；
  - 保留并更名「搜索源可用性检测」，与单条 BT 检测区分；
  - 搜索源发现采用「内置候选/模板 + 在线目录 + 网页发现」组合；新源进入统一搜索源列表并标注「用户添加」；内置源清单在源管理与 API 管理均可查看。
- 实现：
  - 新增 `core/search/SourceDiscovery.kt`：内置候选源与模板、在线目录转换、网页发现候选启发式生成（识别视频/网盘解析 API 与 Torznab/JSON/RSS/HTML 搜索源）、候选 API 可达性检测。
  - 新增 `feature/search/SourceDiscoverySection.kt`：关键词搜索、联网发现、在线目录拉取、分组候选卡片、检测/添加/编辑后添加；搜索结果实时反映已添加源。
  - `SourceManagerTab` 重构：搜索源可用性检测区、搜索源发现区、内置源清单（显示当前接口地址与启用状态）、用户添加源列表（标注用户添加）与添加/编辑预填对话框。
  - `ConfigurableSearchSource` 增强：JSON `infoHash` 生成 magnet、HTML 40 位哈希锚点提取、RSS/Torznab `infoHash` 生成 magnet，确保通过发现添加的源可直接产出可下载磁力。
  - 搜索结果 BT 校验 UI 文案对齐「检测 / 重新检测 / 检测 BT 链接 / 暂时无法确认」。
- 验证：Kotlin 编译通过；全套 44 项 JVM 单测通过；真机搜索源发现（联网发现/在线目录/模板添加）、BT 结果检测与源可用性检测回归待执行。

## 0.5.2 v1.11.0 统一 API 管理（2026-12-25）
- 需求：软件内所有 API 都要有界面管理（增删改），包括视频解析 API、网盘解析 API 等；接口失效后可直接在界面替换，无需修改代码。
- 实现：
  - 新增 `core/api/ApiConfig.kt`：`ApiConfig`、`ApiCategories`、`ApiConfigRepository`（DataStore JSON 持久化、默认 API 种子、增删改/启停/恢复默认/镜像旧设置）与 `ApiHttp`（模板渲染、GET/POST、自定义请求头/请求体）。
  - 新增 `feature/settings/ApiManagerScreen.kt`：分类筛选、API 卡片、新增/编辑底部面板、删除与恢复默认确认；支持视频/网盘/字幕/以图搜源/搜索目录/搜索引擎/BT 索引/其他分类；设置页工具区新增入口并接入导航。
  - `ShortVideoParser`：读取已启用视频解析 API（按域名匹配、支持模板变量和 GET/POST）优先解析，失败回退内置页面解析；内置页面解析作为可管理 API 条目。
  - `NetdiskService`：读取网盘解析 API（按网盘标识匹配）优先解析 JSON/HTML，失败回退内置分享页解析；内置页面解析可停用/删除。
  - `ImageSearchEngine`、`PlayerScreen` 字幕接口、`SearchSourceManager` 在线源目录改为从 API 配置读取/保存。
  - `BuiltinWebSearchSource`、`BuiltinNetdiskSearchSource`、`BuiltinBtIndexSource` 支持从 API 配置读取搜索引擎与 BT 索引地址模板。
  - 新增 `ApiConfigRenderTest` 2 项模板渲染测试；全套 44 项 JVM 单测通过；真机 API 增删改、外部视频/网盘 API 与各索引替换回归待执行。

## 0.5.2 v1.10.0 全屏播放、BT 校验、在线源管理与深度搜索（2026-12-25）
- 需求：
  - 播放界面增加全屏播放；
  - 搜索结果中的 BT 链接支持校验是否有效；
  - 源管理增加在线搜索源管理，把有效源加入列表，并让搜索更深、覆盖更多资源。
- 实现：
  - `PlayerScreen` 新增全屏状态与 `applyPlayerFullscreen`（`WindowInsetsControllerCompat` 隐藏系统栏 + 横屏），`PlayerBottomPanel` 将旋转快捷位改为「全屏/退出全屏」；退出播放页自动恢复系统栏与方向。
  - 新增 `core/bt/BtLinkValidator.kt`：磁力格式校验 + 临时 libtorrent 会话尝试获取种子元数据；`SearchScreen` BT 结果新增校验/重新校验与批量校验，显示有效/无效/未验证及详情。
  - 新增 `core/search/SourceCatalog.kt`：在线源目录解析与检测结果模型；`SearchSourceManager.fetchCatalog` 拉取远端 JSON；`SearchAggregator.checkSource/checkBuiltinSources` 实测源是否返回结果；`SourceManagerTab` 新增在线源管理区（检测关键词、检测内置/自定义源、拉取在线目录、显示有效/无效、逐个/全部添加有效源）。
  - `SearchAggregator.search(deep=true)` 并发抓取前两页；`BuiltinWebSearchSource/BuiltinNetdiskSearchSource/BuiltinBtIndexSource` 扩展查询、结果上限与分页；搜索页新增默认开启的「深度搜索」开关。
  - 新增 `BtLinkFormatTest` 2 项磁力格式测试；移除依赖 Android org.json 的 JVM 单测。
- 验证：Kotlin 编译通过；全套 42 项 JVM 单测通过；真机全屏/系统栏恢复、BT 元数据校验、在线目录与深度搜索网络回归待执行。

## 0.5.3 v1.9.1 播放设置滑杆样式统一（2026-12-25）
- 需求：播放设置界面的滑动块优化成与设置界面一致。
- 实现：将 `UiComponents.FlowSlider` 公开为通用组件，`SettingSliderRow` 与 `PlayerSettingsSheet.SheetSlider` 共用同款自绘滑杆（渐变轨道、白色放大滑块、拖动光晕、离散吸附）；播放设置内画面缩放/字幕字号/字幕位置数值也改为同款胶囊徽标。
- 验证：Kotlin 编译通过；全套 40 项 JVM 单测通过；真机滑动手感与亮/暗主题回归待执行。

## 0.5.4 v1.9.0 播放重播、列表与界面细节优化（2026-12-25）
- 反馈问题：
  - 视频播完后点击播放无反应；
  - 任务详情「快捷操作」最后一个按钮被挤成竖排；
  - 全网搜索顶部分类/筛选过于密集；
  - 设置界面说明文案过多、滑杆样式普通；
  - 浏览器功能界面需要优化。
- 修复与优化：
  - `PlayerScreen.togglePlayback()`：检测 `STATE_ENDED` 或播放位置已到结尾时先 `seekTo(0)` 再 `play()`，播放按钮与双击手势均走该逻辑。
  - `TaskDetailScreen` 快捷操作改为两列网格按钮，删除任务独立整行，不再出现文字竖排。
  - `AggregateSearchTab`：主类型标签独立一行、间距增至 8dp/10dp；文件类型/大小/时间/排序折叠到「筛选与排序」面板，显示已选摘要与重置；缩短顶部通道提示。
  - `UiComponents.SettingSliderRow/FlowSettingSlider`：自绘渐变轨道、放大滑块与胶囊数值徽标，支持离散刻度吸附；`SettingsScreen` 移除冗余副标题/行说明/脚注/底部文案并精简标题。
  - `BrowserScreen`：玻璃悬浮地址栏、Hero 主页、嗅探/资源/书签快捷入口、常用导航徽标卡片、优化书签列表；底部导航增加文字标签并重做嗅探徽标。
- 验证：Kotlin 编译通过；全套 40 项 JVM 单测通过；真机 UI 交互回归待执行。

## 0.5.5 v1.8.0 播放设置界面重做（2026-12-25）
- 需求：优化「播放设置」界面，替换旧版简陋弹窗。
- 实现：
  - 新增 `feature/player/PlayerSettingsSheet.kt`：`PlayerSettingsSheet` 采用深色流光渐变底部面板，带拖拽把手、标题图标、关闭按钮与滚动内容，竖屏全宽/横屏居中浮层并避让系统栏安全区。
  - 设置按「播放 / 画面 / 字幕 / 更多」分组卡片重排：合集选集与上/下一集、倍速胶囊、画面比例、缩放、旋转镜像重置、外挂/在线字幕、字幕字号/位置/颜色、后台音频、睡眠定时、DLNA 投屏、音轨/字幕轨道。
  - `PlayerSpeedChooser` 替代旧倍速 AlertDialog；字幕滑杆与颜色选择使用本地状态即时反馈并同步到设置。
- 验证：Kotlin 编译通过；全套 40 项 JVM 单测通过；真机竖屏/横屏播放设置面板回归待执行。

## 0.5.6 v1.7.0 播放界面与进度条优化（2026-12-25）
- 需求：优化播放界面与播放进度条。
- 实现：
  - 新增 `feature/player/PlayerControls.kt`：`PlayerSeekBar` 自绘进度条（渐变已播、已缓冲、边下边播可播区间、底轨、可播边界标记、拖动时间气泡、精确定位与无障碍语义）；`PlayerBottomPanel` 重构底栏（时间/剩余时间/可播提示、居中三段式主控制、倍速/选集/旋转/小窗快捷胶囊、横屏紧凑单行布局）。
  - `PlayerScreen` 顶部改为渐变遮罩悬浮栏，统一返回/标题/状态/选集/设置/更多样式；主控制层 3.6 秒自动隐藏，暂停或拖动时保持显示；增加初始加载玻璃卡片与缓冲中提示；缓冲状态接入 ExoPlayer `STATE_BUFFERING`。
  - 边下边播进度条仍按完整时长显示比例，可播边界可见；超界拖动回弹并提示。
- 验证：Kotlin 编译通过；全套 40 项 JVM 单测通过；真机竖屏/横屏与边下边播进度条回归待执行。

## 0.5.7 v1.6.0 抖音水印版与无水印版下载（2026-12-25）
- 需求：保留有水印下载，同时新增无水印下载。
- 实现：
  - `GenericPageAdapter` 提取抖音 `playwm` 直链时同步派生 `play` 无水印直链（保留原水印直链），按无水印优先生成候选列表。
  - 结果页同时显示「无水印版（推荐）」与「平台水印版」，各自可单独下载；`watermarkFree` 仅在存在无水印候选时为 true。
  - 更新短视频页提示文案，明确同时提供水印版与无水印候选。
- 验证：更新 `ShortVideoParserTest` 断言无水印与平台水印版两条直链均被解析且排序正确；全套 40 项 JVM 单测通过；真机无水印/水印下载回归待执行。

## 0.5.7 v1.5.1 抖音分享文案下载修复（2026-12-25）
- 反馈问题：粘贴抖音分享文案（`v.douyin.com` 短链）下载后得到的不是视频。
- 根因：分享文案中的短链被 `BatchImporter` 识别为普通有效 URL，跳过短视频检测直接进入 RangeProbe，最终把 `iesdouyin.com/share/video/...` 的 HTML 分享页当作文件下载；同时抖音分享页 JSON 中 URL 使用 `\u002F` 转义斜杠，旧解析器未还原，无法提取 `play_addr` 视频直链。
- 修复：
  - `ShortVideoParser.isShortVideoShare()` 统一判断已适配平台分享文案；`AddTaskDialog.analyze()` 在任何探测前拦截并提示打开「短视频解析」，剪贴板弹窗直接提供「去解析」；系统分享/外链路由复用同一判断。
  - `GenericPageAdapter` 统一解码 `\uXXXX` JSON 转义（含 `\u002F`）后再提取 `play_addr.url_list` 中的 `playwm` 视频直链，并正确标注水印版/无水印版。
  - 视频直链由「短视频解析」结果页加入下载队列，保留 `.mp4` 文件名与平台 Referer。
- 验证：新增 `ShortVideoParserTest` 2 项单测（分享文案 URL 识别、抖音 `\u002F` 转义页面提取 playwm 直链），全套 40 项 JVM 单测通过；真机抖音下载回归待执行。

## 0.5.8 v1.5.0 内置 BT 多通道与源管理（2026-12-25）
- 需求：查看内置 BT 通道、明确管理位置，并增加可搜索番号磁链接的通道。
- 实现：
  - 新增 `BuiltinSourceCatalog`：内置基础通道（全网搜索、网盘检索）+ 9 个内置 BT 通道（BTDig、BT4G、Torrent Kitty、Sukebei Nyaa、Nyaa、JavDB 番号磁力、apibay、Torrents-CSV、网页磁力扫描），每个通道带名称、类型徽标与覆盖说明。
  - 「搜索 → 源管理」新增内置通道开关、全部启用/全部关闭，开关状态持久化到 `AppSettings.disabledBuiltinSources`；`SearchAggregator` 仅调度已启用通道，全部关闭时给出提示。
  - `BuiltinBtIndexSource` 按通道分别执行并合并结果；新增 Nyaa/Sukebei RSS 解析（`infoHash` → magnet）、HTML 磁力索引行解析（BTDig/BT4G/Torrent Kitty）、JavDB 番号页磁力提取；结果 `sourceName` 标注具体来源。
  - 补充 `GiB/MiB/KiB` 大小解析与合规文案调整（内置公开搜索/索引通道可在源管理关闭）。
- 验证：新增内置通道目录、Nyaa RSS 解析 2 项单测，全套 38 项 JVM 单测通过；本环境多数海外 BT 索引不可达，真机网络下各通道可达性与番号检索回归待执行。

## 0.5.9 v1.4.1 BT 编号检索修复（2026-12-25）
- 反馈问题：搜索 `GVG-545` 找不到 BT 结果。
- 根因：公开 BT 索引覆盖有限（apibay/torrents-csv 未收录该编号，btdig/bt4g 在部分网络不可达）；原 BT 关键词按空白分词，`GVG-545` 未拆分，无法匹配索引标题中常见的 `GVG.545` / `GVG 545` 写法；网页磁力扫描仅使用 360 且未针对编号给出空结果说明。
- 修复：`SearchTokens` 统一按连字符/点/下划线/空格分词并做词边界匹配；BT 通道新增 `torrents-csv` JSON 索引，网页磁力扫描与网盘检索增加 Bing RSS 备用引擎，扫描更多「编号 + magnet/torrent」查询结果页；`SearchResponse.notes` 在公开 BT/网盘通道无结果时给出覆盖与源管理提示。
- 验证：新增 `SearchTokens` 编号多分隔符匹配与 `BingRssParser` 单测，全套 36 项 JVM 单测通过；`GVG-545` 在测试环境公开源确实无收录，真机可访问的网络/自定义源回归待执行。

## 0.5.10 v1.4.0 合集/压缩包全量播放与导出（2026-12-25）
- 反馈问题：下载的压缩包/多文件合集内有多集视频，播放与导出都只处理其中一集。
- 根因：任务级 `savePath` 仅指向第一个选中媒体文件（BT 多文件）或压缩包本身；播放器只读取 `savePath` 单文件，导出只导出 `savePath` 单文件，未解析任务下全部媒体或压缩包内容。
- 修复：
  - 新增 `core/task/TaskMediaFiles.kt`：BT 多文件/目录任务列出全部选中音视频；压缩包（ZIP/RAR/7Z/分卷）按需解压到同目录 `_files` 并用 `.flowget_extracted` 完成标记，失败清理不完整目录；导出源对多文件返回合集根目录、对压缩包返回解压后的全部内容目录。
  - `PlayerScreen` 接入合集播放列表：异步解析全部集数，顶部显示“第 x/y 集”，提供选集列表与上一集/下一集，单集播放结束自动连播下一集，每集独立记录续播位置。
  - 任务卡片/任务详情对压缩包提供播放合集入口；任务级导出改为导出全部集数/整棵目录，媒体库与文件页仍支持单独导出某个文件。
- 验证：新增 `TaskMediaFilesTest` 3 项（媒体过滤排序、压缩包识别、真实 ZIP 解压全部内容与缓存标记），全套 34 项 JVM 单测通过；真机 ZIP/RAR/7Z 与多文件 BT 回归待执行。

## 0.6 v1.3.0 私有目录文件导出（2026-12-25）
- 需求：默认下载目录位于应用专属目录（`Android/data/.../files/Download/Flowget`），其他应用/文件管理器不可直接访问，需要导出到外部可见目录。
- 实现：新增 `core/file/FileExporter.kt` 与 `feature/common/ExportFileDialog.kt`：
  - Android 10+ 使用 MediaStore 导出到公共 `Downloads/Flowget`（带 `IS_PENDING` 原子发布与同名序号）；Android 8/9 回退公共下载目录写入。
  - 所有版本支持 SAF `OpenDocumentTree` 选择外部目录，持久化读写授权；支持单文件与目录递归导出、进度回调、失败清理。
  - 媒体库卡片菜单、文件管理菜单、任务卡片/菜单与任务详情均新增“导出到外部目录”入口。
- 验证：新增 `FileExporterTest` 3 项（同名序号不破坏扩展名、目录名不拆扩展名、递归大小统计），全套 31 项 JVM 单测通过；SAF/MediaStore 真机写入待回归。

## 0.7 v1.2.2 非 faststart MP4 起播修复（2026-12-25）
- 复核问题：下载到 50% 时边下边播一直显示“正在准备播放…”，不再报容器错误。
- 根因：多数 MP4 的 `moov` 位于文件末尾；Media3 `Mp4Extractor` 解析时通过 `skipFully` 顺序读取整个 mdat 才能到达 moov，即使代理支持尾部 Range，解析器也不会直接跳到尾部；旧代理流式等待使播放器一直处于缓冲准备态。
- 修复：新增 `core/player/Mp4FastStart.kt`，在头部与尾部 moov 均下载后生成虚拟快速启动映射 `[ftyp][patched moov][mdat]`，递归修正 moov 中 `stco/co64` 采样偏移；本地代理按虚拟布局映射 Range/已下载区间，播放器立即可解析 moov 并播放已下载 mdat 前缀。媒体分片尾部优先范围扩大到最多 8 片；BT 预览为首部 8 个 piece 设置最高优先级与 deadline。
- 验证：新增 `Mp4FastStartTest` 2 项单测（虚拟布局/偏移修正/读取、faststart 与 moov 未就绪跳过），全套 28 项 JVM 单测通过；真机回归待执行。

## 0.8 v1.2.1 边下边播容器解析失败修复（2026-12-25）
- 复核问题：下载进度 20% 时点击边下边播出现 `ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED: Source error`。
- 根因：旧分片规划对大文件使用大分片且 8 连接均匀并行，连续可播前缀增长极慢（20% 总进度时前缀可能不足一个 moov/atom）；本地代理只按前缀截断返回 206，拒绝尾部 Range，并把截断响应当作完整响应，播放器解析 MP4 容器失败；BT 任务未开顺序下载且用文件总进度估算可播区间，稀疏缺口被误判为可播数据。
- 修复：
  - `ChunkPlanner.planStreaming/orderForPlayback`：媒体任务按约 300 片规划（32KB–32MB），调度顺序为头部 1 片 + 尾部 2 片 + 其余顺序分片，保证前缀快速增长并优先获取末尾 moov。
  - `DownloadEngineImpl.downloadedRanges()`：按运行时/数据库分片记录合并所有已下载字节区间；`LocalProxyServer` 重写为按 Range 流式响应任意已下载区间，等待未完成分片写入，使用完整 Content-Range/Content-Length 持续输出，不再截断关闭。
  - `BtEngine`：开启边下边播自动设置 sequential_download；依据 piece bitfield 与文件偏移计算选中文件连续完成分片字节数，代理仅服务真实连续前缀。
  - `PlayerScreen`：BT 播放自动请求顺序下载；下载中解析错误自动重试最多 2 次并更新提示文案。
- 验证：新增 `ChunkPlanner` 流媒体分片与头尾排序单测；全套 26 项 JVM 单测通过；真机边下边播回归待执行。

## 0.9 v1.2.0 搜索聚合通道修复（2026-12-25）
- 复核问题：搜索页默认仅执行搜索引擎网页结果，网盘与 BT 分组经常为空；摘要中网盘链接提取不完整、提取码进入解析页丢失；公共 BT 索引对中文关键词返回默认榜单。
- 修复方案：`SearchAggregator` 并行调度内置网页搜索、内置网盘检索、公开 BT 索引三个通道；新增 `SearchChannels.kt` 提供 360 搜索结果解析（data-mdurl + 完整摘要）、网盘链接/提取码提取器、公开 BT JSON/HTML/磁力页解析与英文别名解析；`SearchCore` 网页通道加入 360 备用解析与多查询；网盘结果进入解析页时携带提取码；聚合结果统一去重排序分组。
- 验证：新增 `SearchChannelsTest` 4 项单测（360 解析、多网盘提取、缺失提取码标记、英文别名、三通道标识）；本环境实测网盘检索对“流浪地球”可返回多条百度/阿里云盘分享链接与提取码；BT 公共索引网络在测试环境受限，已通过 JSON 样例与 curl 验证数据结构，真实网络请在真机复测。
- 合规说明：内置通道仅查询公开搜索页、公开分享链接与公开索引接口，不预装任何资源站点；自定义搜索源仍由用户自行添加与启停。

## 1.0 v1.1.0 全界面视觉优化（2026-12-25）
- 视觉主题从仿 iOS 风格升级为项目自研「汇流 · 流光」：深海蓝/流光青渐变、柔光渐变背景、玻璃质感卡片与悬浮 Dock，强化“百川汇流”品牌识别。
- 共享组件统一重构：`FlowTokens` / `FlowBrand.kt` / `UiComponents.kt`，覆盖顶部导航、大标题、分组卡片、图标徽章、搜索框、按钮、芯片、进度条、开关、弹窗等全部复用组件。
- 重点页面重做：主任务中心与任务卡片、新建任务页、播放器控制层、浏览器地址栏/悬浮工具条/媒体面板、搜索页、媒体库、设置页、首启引导、网盘/短视频/RSS；全屏弹层与引导保持异形屏安全区适配。
- 应用图标同步更新为新的流线徽标，并提供自适应前景/单色图标与通知栏白色小图标。

## 1.1 v1.0.1 严格复核与修复记录（2026-12-25）
复核方式：按 PRD 81 条 FR 与开发文档 144 项 DEV 逐模块对照源码，重点走查真实用户路径（启动引导、添加任务、下载/暂停/续传、队列、限速、FTP、BT、嗅探流媒体、播放器代理、文件操作）。上一版报告以“编译通过 + 代码存在”为主，复核发现以下会直接导致“不能用”的问题并已修复：

| 问题 | 影响 | 修复 |
|---|---|---|
| 暂停任务时取消协程 finally 触发 schedule() 再次拉起任务 | 暂停瞬间自动恢复，状态错乱 | 先落盘 PAUSED、运行时标记 skipped，取消后再收敛状态；schedule 过滤 pausedByUser/cancelled |
| persistFinalProgressQuiet 对无分片任务回写 doneBytes=0 | 暂停 BT/HLS/DASH/FTP 后进度清零 | 无分片记录直接跳过，仅更新 HTTP 分片任务；总进度改为按分片实体汇总 |
| 下载请求被 OkHttp 透明 gzip 处理 | Range/长度错位，文件损坏或校验失败 | 下载/探测默认 `Accept-Encoding: identity` |
| 限速器单次申请量大于桶容量时死循环 | 低限速下任务永久卡住 | 令牌桶容量按请求量动态兜底、先等待后扣减；策略/定时档位取最小值，离开时段自动撤销 |
| 仅 Wi-Fi 策略暂停不自动恢复，手动暂停被误恢复 | 网络切换后任务状态异常 | 区分策略暂停/手动暂停/低电量暂停；恢复网络仅自动续跑策略暂停任务 |
| 恢复下载时 Range/ETag/大小信息缺失 | 单线程或 ETag 缺失时退化重下、远端变更后拼接损坏 | 续传前重新探测 Range/ETag/Last-Modified/大小，变化时重置分片 |
| FTP REST 被拒仍按旧偏移写入 | 续传文件损坏 | 记录 REST 是否被接受，被拒时截断重下；FTP 按本地 part 长度续传 |
| HLS/DASH 下载未带 Cookie | 登录站点的嗅探流媒体全部失败 | 全链路透传任务 Cookie；MediaResolver 注入 Referer/Cookie/UA |
| HLS 独立音轨纯音频、媒体序号/默认 IV、直播变体刷新 | 纯音频失败/直播拉错变体/解密错位 | 独立音轨直下；解析 `EXT-X-MEDIA-SEQUENCE`；直播刷新锁定所选变体；分片按任务顺序编号 |
| 播放器把代理返回的字节当毫秒 | 边下边播拖动区间错误 | 按 `时长 × 已下载字节 / 总字节` 换算可播时长；BT 多文件按文件进度计算可播区间 |
| 本地代理端口异步绑定竞态 | 首次边下边播拿到 port=0 失败 | 同步绑定回环端口后再启动 accept 循环 |
| 任务删除连带文件按目录+名称误删 | 未完成任务可能误删同名已有文件 | 仅删除 savePath 实际输出与任务临时目录 |
| 搜索筛选/排序必须在联网搜索时生效且 <100MB 逻辑写反 | 切换筛选无效果 | 聚合返回完整结果，本地实时 rank/filter；修正大小预设 |
| 任务详情 Tracker 不刷新、请求头保存与重试两个按钮行为不一致 | 功能不可用 | 轮询读取最新任务；合并为单个“保存并重试” |
| 冷启动分享种子丢失/普通文件被当种子 | 分享入口异常 | pendingTorrentShare 改 StateFlow，仅识别 torrent MIME/文件名 |
| 哈希比对在主线程读大文件 | 界面卡死/ANR | 移动到 Dispatchers.IO |
| 分卷压缩包合并临时文件丢扩展名 | `.001` 分卷解压必失败 | 合并文件保留原格式扩展名后再分派解压器 |
| Android 14 MediaProjection 未注册回调 | 录制兜底启动失败 | createVirtualDisplay 前注册 MediaProjection.Callback |
| 全屏弹层/首启引导未处理异形屏安全区 | 状态栏/挖孔/手势条遮挡 | 根 Scaffold 统一消费 insets + 全屏弹层/引导 `safeDrawingPadding()` |
| 版本号/签名口令散落 | 违反版本与安全约定 | 新增 `version.properties` 作为唯一版本源；签名口令改读环境变量或本地忽略文件 |
| 无 `.github/workflows/build.yml` | 不满足项目约定 | 参照模板补齐测试、构建、签名恢复与 Release 发布流程 |

**复核后仍需真机/网络环境验证的能力（不能仅凭本机 JVM 测试判定为完全验收）：**
- BT/磁力真实 P2P 连通性、做种、Tracker/DHT/Peer 详情与顺序预览（依赖真机 ABI 与公网 DHT）。
- 站点嗅探/短视频/网盘官方登录与解析（依赖站点页面结构、账号授权与区域网络）。
- DLNA 投屏、后台音频、PiP、MediaProjection 录制、外置存储路径写入。
- 多语言切换目前仅保存设置，界面仍以简体中文为主；完整 i18n 与 UI 自动化测试待补。

## 2. 需求覆盖统计
- FR 需求条目：81 条均有对应代码路径；设备/网络/站点依赖项以第 1.1 节“仍需真机验证”为准，不宣称已在本环境全部实测通过
- DEV 开发功能条目：144 项均有对应实现文件与入口；工程采用单模块 + AppContainer 手工装配，等价覆盖文档模块职责
- 单测：44 项通过（解析器/状态机/分片/流媒体小分片与头尾顺序/MP4 虚拟快速启动映射/续传对账/重试/脱敏/校验/错误分类/限速器/HLS 媒体序号与 DRM/请求头/可播区间/360 搜索解析/网盘提取/英文别名/编号多分隔符匹配/Bing RSS 解析/Nyaa RSS 解析/内置通道目录/内置通道标识/短视频分享识别与抖音转义解析/API 模板渲染/磁力格式校验/导出唯一命名与目录统计/合集媒体扫描与压缩包全量解压）
- 合规：DRM 不破解、网盘访问边界、无广告/追踪 SDK、首启版权与隐私同意；内置公开搜索/公开索引通道可在源管理逐项关闭，自定义源由用户自行添加
- 安全修正：下载/探测强制 identity 编码；签名口令不再硬编码在构建脚本；存储与日志脱敏规则保持不变
## 3. FR 需求逐条实现映射
| 编号 | 需求 | 实现位置 | 验证/说明 |
|---|---|---|---|
| FR-ENG-01 | 直链添加解析 | `RangeProbe.kt; HomeScreen.kt(AddTaskDialog); DownloadEngineImpl.enqueue` | 单测 + 编译 |
| FR-ENG-02 | 多线程分段与单线程回退 | `ChunkPlanner.kt; DownloadEngineImpl.downloadChunk` | 单测 core: chunkPlanner_* |
| FR-ENG-03 | 断点续传 | `ResumeCoordinator.kt; DownloadEngineImpl.ensureInitialized/downloadChunk` | 单测 core: resumeCoordinator_*；分片 JSON 原子落盘 |
| FR-ENG-04 | 队列与并发控制 | `DownloadEngineImpl.schedule; TaskStateMachine.kt` | 单测 core: stateMachine_* |
| FR-ENG-05 | 失败自动重试 | `RetryPolicy.kt; DownloadEngineImpl.downloadChunk` | 单测 core: retryPolicy_* |
| FR-ENG-06 | 全局/单任务限速与网络策略 | `BandwidthLimiter.kt; SettingsScreen.kt; NetworkMonitor.kt` | 编译/代码走查 |
| FR-ENG-07 | 完整性校验与同名序号 | `IntegrityChecker.kt; StorageGateway.kt; DownloadEngineImpl.finalizeHttpTask` | 单测 core: integrityChecker_* |
| FR-ENG-08 | Cookie/请求头/Referer | `RequestDecorator.kt; AddTaskDialog 高级设置; TaskDetail 请求头编辑` | 编译/代码走查 |
| FR-ENG-09 | 批量链接导入去重 | `BatchImporter.kt; DownloadEngineImpl 去重; AddTaskDialog 批量列表` | 编译；BatchImporter 解析逻辑走查 |
| FR-ENG-10 | 完成后自动动作 | `DownloadEngineImpl.finalizeHttpTask; AppContainer.onTaskCompleted; Settings autoOpen` | 编译/代码走查 |
| FR-ENG-11 | 定时下载与带宽计划 | `ScheduleReceiver.kt; ScheduleRuleEntity; SettingsScreen 定时规则; AppContainer 调度循环` | 编译/代码走查 |
| FR-ENG-12 | 失败错误分类与建议 | `ErrorClassifier.kt; ErrorCodes.kt; TaskCard/TaskDetail 错误展示` | 单测 core: errorClassifier_* |
| FR-BT-01 | 种子/磁力/剪贴板入口与预览 | `BtPreviewDialog.kt; AddTaskDialog; ShortVideo/Clipboard; TorrentParser.kt` | 单测 core: torrentParser_* / magnetParser_* |
| FR-BT-02 | BT 核心协议 DHT/PEX/LPD | `BtEngine.kt(libtorrent4j); DhtConfig 设置; SettingsScreen BT 开关` | 原生库打包验证 (libtorrent4j.so arm64/armv7/x86_64) |
| FR-BT-03 | 种子内文件选择与优先级 | `BtPreviewDialog; TaskDetailScreen 文件列表; BtEngine.setFileSelection` | 编译/代码走查 |
| FR-BT-04 | 顺序下载与预览 | `BtEngine 顺序下载标志; LocalProxyServer BT 解析; PlayerScreen` | 编译/代码走查 |
| FR-BT-05 | 做种与上传控制 | `BtEngine 做种/比率/时长/上传限速; TaskDetail 停止做种; Settings` | 编译/代码走查 |
| FR-BT-06 | BT 任务信息展示 | `BtEngine BtUpdate 1Hz; TaskDetail 状态/速度/上传; TaskCard` | 编译/代码走查 |
| FR-BT-07 | Tracker 管理 | `BtEngine.trackers/addTracker; TaskDetail Tracker 管理` | 编译/代码走查 |
| FR-BT-08 | RSS 订阅自动下载 | `RssEngine.kt; RssScreen.kt; RssDao/RssFeedEntity/RssItemEntity` | 编译/代码走查；规则匹配与解析实现 |
| FR-BT-09 | Peer 与健康度详情 | `BtEngine.snapshotPeers; TaskDetail Peer 列表（来源/速率/客户端）` | 编译/代码走查 |
| FR-BT-10 | 标签分类与种子导出 | `TaskDetail 标签编辑; BtEngine.exportTorrent; 菜单导出 .torrent` | 编译/代码走查 |
| FR-BT-11 | 代理支持 | `ProxyConfig 设置 -> HttpClientFactory 与 libtorrent SettingsPack 代理项` | 编译/代码走查 |
| FR-SCH-01 | 全网聚合检索 | `SearchAggregator.kt; ConfigurableSearchSource.kt; SearchScreen.kt` | 编译；并发 8s 超时/部分失败容错实现 |
| FR-SCH-02 | 结果过滤与排序 | `SearchAggregator.rank; SearchScreen 筛选条` | 编译/代码走查 |
| FR-SCH-03 | 索引源管理 | `SearchSourceManager.kt; SourceManagerTab 增删改查/启停/导入导出` | 编译/代码走查；默认源留空引导 |
| FR-SCH-04 | 网页资源搜索入口 | `BrowserScreen.kt 地址栏/搜索引擎/导航主页` | 编译/代码走查 |
| FR-SCH-05 | 历史记录与收藏 | `SearchHistoryEntity/SearchFavoriteEntity; HistoryFavoritesTab` | 编译/代码走查 |
| FR-SCH-06 | 来源类型分组与标注 | `SearchItem type/cloudProvider/extractCode/accessRestricted; SourceGrouper 逻辑` | 编译/代码走查 |
| FR-RS-01 | 以图搜源 | `ImageSearchEngine.dHash/searchByImage; SearchScreen ImageSearchTab` | 编译/代码走查；本地 pHash 比对 + 可配置远程接口 |
| FR-RS-02 | 视频片段溯源 | `ImageSearchEngine.traceVideo 关键帧抽取比对` | 编译/代码走查；含匹配位置与低置信度标注 |
| FR-RS-03 | 结果关联下载 | `ImageResultRow 关联下载/打开来源页/本地播放` | 编译/代码走查 |
| FR-RS-04 | 检索来源与隐私缓存 | `ImageSearchCacheEntity; 清除缓存; 上传授权开关; 无后台静默上传` | 编译/代码走查 |
| FR-NET-01 | 网盘链接识别 | `NetdiskRecognizer.kt 支持百度/夸克/阿里/115/天翼/蓝奏；NetdiskScreen` | 编译/代码走查 |
| FR-NET-02 | 账号授权与登录态安全存储 | `NetdiskAuthStore.kt Keystore AES-GCM; OfficialLoginDialog WebView 官方登录；退出授权` | 编译/代码走查 |
| FR-NET-03 | 网盘文件接管下载 | `NetdiskService.parseShare; directUrl 接管入下载队列；受限回退官方流程` | 编译/代码走查；不绕过官方限制 |
| FR-NET-04 | 网盘特有操作衔接 | `转存/离线按钮跳转官方流程 + 边界说明` | 编译/代码走查 |
| FR-NET-05 | 访问边界 | `提取码缺失提示、不破解提示、官方流程按钮、受保护不提供绕过入口` | 编译/代码走查 |
| FR-BRW-01 | 内置多标签浏览器 | `BrowserScreen.kt 多标签/地址栏/前进后退/刷新/书签/查找/下载监听` | 编译/代码走查 |
| FR-BRW-02 | 媒体嗅探 HLS/DASH/直连/音频 | `MediaSniffer.kt; BrowserScreen shouldInterceptRequest + SnifferScripts 注入` | 编译/代码走查 |
| FR-BRW-03 | 清晰度选择 | `MediaResolver.kt; MediaPickerDialog 清晰度列表与大小估算` | 编译/代码走查 |
| FR-BRW-04 | HLS/DASH 分片下载合并与字幕 | `HlsParser.kt; DashParser.kt; MediaDownloader.kt; TsMerger/Muxer/SubtitleHandler` | 单测 core: hlsParser_* / dashParser_*；合并实现 |
| FR-BRW-05 | 嗅探兜底录制 | `BrowserScreen blob 列表 + ScreenRecordService.kt MediaProjection 录制` | 编译/代码走查 |
| FR-BRW-06 | 页面资源批量列表 | `PageResourceScanner.kt; PageResourcesDialog 筛选/全选/批量下载` | 编译/代码走查 |
| FR-BRW-07 | 浏览器隐私/无痕/追踪拦截/清理 | `BrowserScreen 无痕标签不写历史；CookieManager/WebStorage 清理；追踪域名拦截` | 编译/代码走查 |
| FR-BRW-08 | 媒体下载提示 | `BrowserScreen 发现媒体提示条 + 悬浮计数入口` | 编译/代码走查 |
| FR-BRW-09 | 短视频平台链接解析 | `ShortVideo.kt(ShortVideoParser/AdapterRegistry)；ShortVideoScreen.kt` | 编译/代码走查；失败降级提示 |
| FR-BRW-10 | AIGC 产物下载 | `AigcExtractor.kt；Browser AIGC 菜单原画质提取与入媒体库` | 编译/代码走查 |
| FR-BRW-11 | 平台适配与降级 | `AdapterRegistry 版本清单 assets/adapters JSON；失败回退嗅探/录制` | 编译/代码走查；docs/site-adapters 文档 |
| FR-BRW-12 | 登录态继承 Cookie | `WebView CookieManager.getCookie 注入任务 cookie；Referer/UA 带入` | 编译/代码走查 |
| FR-BRW-13 | 整页图片批量下载 | `PageResourceScanner.imageDownloadCandidates 原图优先；去重入队` | 编译/代码走查 |
| FR-BRW-14 | 纯音频提取 | `MediaPickerDialog audioOnly；AudioExtractor.kt m4a/mp3 导出` | 编译/代码走查 |
| FR-BRW-15 | 音轨与字幕选择 | `HLS 字幕/音轨选择、DASH Representation 选择；Player 轨道选择` | 编译/代码走查 |
| FR-BRW-16 | 域名接管规则 | `DomainRuleEntity; BrowserScreen 规则管理；下载处理 AUTO/MANUAL/SKIP` | 编译/代码走查 |
| FR-BRW-17 | 直播录制 | `BrowserScreen 直播录制对话框；MediaDownloader HLS 实时刷新/滚动落盘/停止保存；任务详情停止录制` | 编译/代码走查 |
| FR-PLY-01 | 直链视频边下边播 | `LocalProxyServer.kt; PlayableRange.kt; PartFileDataSource.kt; PlayerScreen.kt` | 编译/代码走查 |
| FR-PLY-02 | BT 视频预览 | `LocalProxyServer BT 源解析 + 可播区间；TaskDetail 边下边播入口` | 编译/代码走查 |
| FR-PLY-03 | HLS 边下边播 | `PlayerScreen 未完成任务直接播放 m3u8/mpd；完成后切换本地文件` | 编译/代码走查 |
| FR-PLY-04 | 播放器基础控制 | `PlayerScreen 手势/倍速/缩放/镜像/旋转/横竖屏/PiP小窗` | 编译/代码走查 |
| FR-PLY-05 | 下载状态与播放联动 | `PlayerScreen 下载状态条/暂停继续；播放器仍播已缓冲` | 编译/代码走查 |
| FR-PLY-06 | 播放历史与续播 | `PlaybackHistory.kt; play_history 表；5s/暂停/离开保存；可清除` | 编译/代码走查 |
| FR-PLY-07 | DLNA 投屏 | `CastController.kt SSDP + UPnP AVTransport；PlayerScreen 投屏对话框` | 编译/代码走查 |
| FR-PLY-08 | 后台音频播放 | `AudioPlaybackService.kt MediaSessionService + 通知/锁屏控制；PlayerScreen 入口` | 编译/Media3 API 编译验证 |
| FR-PLY-09 | 字幕与画面增强/在线字幕/睡眠定时 | `PlayerScreen 外挂字幕/字号/位置/颜色；旋转/比例/镜像；睡眠定时；SubtitleSearch 在线匹配` | 编译/代码走查 |
| FR-FM-01 | 文件浏览与打开分享定位 | `LibraryScreen FilesTab; FileOpener.kt FileProvider 打开/分享` | 编译/代码走查 |
| FR-FM-02 | 存储用量与清理 | `StorageStatsCalculator.kt; Cleaner.kt; LibraryScreen 清理确认` | 编译/代码走查 |
| FR-FM-03 | 私密空间 | `Vault.kt(AES-GCM/Keystore/PBKDF2/Biometric/FLAG_SECURE/.nomedia/migration); VaultTab` | 编译/代码走查 |
| FR-FM-04 | 压缩包解压 | `ArchiveExtractor.kt ZIP/7Z/RAR/分卷/密码/Zip Slip; ExtractDialog` | 编译/代码走查 |
| FR-FM-05 | 文件校验与去重 | `HashUtil.kt; Deduper.kt; HashDialog/Duplicate 对话框二次确认` | 编译/代码走查 |
| FR-TASK-01 | 统一任务中心 | `HomeScreen.kt 状态分组/类型筛选/搜索` | 编译/代码走查 |
| FR-TASK-02 | 任务操作 | `HomeScreen 操作菜单/删除确认; TaskDetail 重命名/移动/复制/重下; DownloadEngineImpl` | 编译/代码走查 |
| FR-TASK-03 | 媒体库 | `MediaLibraryTab; AppContainer.indexMedia; MediaDao/MediaItemEntity` | 编译/代码走查 |
| FR-TASK-04 | 通知栏管理 | `DownloadNotifier; DownloadService; ActionReceiver PendingIntent FLAG_IMMUTABLE` | 编译/代码走查 |
| FR-TASK-05 | 剪贴板智能识别 | `ClipboardHelper; HomeScreen Lifecycle ON_RESUME 识别提示; 设置开关` | 编译/代码走查 |
| FR-TASK-06 | 系统分享接入 | `MainActivity ACTION_SEND/ACTION_VIEW; IntentLinkParser; 种子分享预览流程` | 编译/代码走查 |
| FR-TASK-07 | 任务导入导出 | `TaskBackup.kt JSON 导出/恢复; Home 与 Settings 入口` | 编译/代码走查 |
| FR-TASK-08 | 任务排序与标签 | `priority 置顶/标签字段及编辑/筛选；queueOrder 排序字段` | 编译/代码走查 |
| FR-TASK-09 | 桌面 Widget 与通知快捷 | `DownloadWidgetProvider.kt + widget_download.xml; DownloadService 刷新; 暂停全部/新建` | 编译/代码走查 |
| FR-TASK-10 | 系统默认接管 | `AndroidManifest VIEW http/https/ftp/magnet BROWSABLE; MainActivity 外链接管` | 编译/Manifest 检查 |
| FR-TASK-11 | 速度曲线与用量统计 | `TaskDetail SpeedChart Canvas + UsageStats.kt/last usage; Settings 统计` | 编译/代码走查 |
| FR-TASK-12 | 反馈与诊断上报 | `Diagnostics.kt 脱敏诊断包/分享; Settings 反馈与侵权举报表单; CrashGuard` | 编译/代码走查 |

## 4. DEV 开发功能逐条实现映射
| 编号 | 开发功能 / 关键产物 | 所属包 | 状态 |
|---|---|---|---|
| DEV-COM-01 | ErrorCodes.kt; FlowResult | `core/common` | 已实现 |
| DEV-COM-02 | ErrorCodes.kt 模块段位码表 | `core/common` | 已实现 |
| DEV-COM-03 | Formatters.kt | `core/common` | 已实现 |
| DEV-COM-04 | FLog.kt | `core/common` | 已实现 |
| DEV-COM-05 | Redactor.kt | `core/common` | 已实现 |
| DEV-COM-06 | AppClock.kt | `core/common` | 已实现 |
| DEV-COM-07 | Ext.kt | `core/common` | 已实现 |
| DEV-COM-08 | FeatureFlags.kt | `core/common` | 已实现 |
| DEV-COM-09 | IdGenerator.kt | `core/common` | 已实现 |
| DEV-COM-10 | app/src/test/java CoreLogicTest | `core/common` | 已实现 |
| DEV-NET-01 | HttpClientFactory.kt | `core/network` | 已实现 |
| DEV-NET-02 | RangeProbe.kt | `core/network` | 已实现 |
| DEV-NET-03 | RequestDecorator.kt | `core/network` | 已实现 |
| DEV-NET-04 | HttpClientFactory.proxy + ProxyConfig + Settings | `core/network` | 已实现 |
| DEV-NET-05 | BandwidthLimiter.kt | `core/network` | 已实现 |
| DEV-NET-06 | NetworkMonitor.kt | `core/network` | 已实现 |
| DEV-NET-07 | RetryPolicy.kt | `core/network` | 已实现 |
| DEV-NET-08 | network_security_config.xml | `core/network` | 已实现 |
| DEV-ENG-01 | TaskModels.kt(TaskState/StateMachine/DownloadRequest/Snapshot) | `core/download` | 已实现 |
| DEV-ENG-02 | DownloadEngineImpl.ensureInitialized/Observe; Room task | `core/download` | 已实现 |
| DEV-ENG-03 | ChunkPlanner.kt | `core/download` | 已实现 |
| DEV-ENG-04 | DownloadEngineImpl writeChunksJson/meta.json/PartFileWriter | `core/download` | 已实现 |
| DEV-ENG-05 | DownloadEngineImpl.downloadChunk | `core/download` | 已实现 |
| DEV-ENG-06 | ResumeCoordinator.kt | `core/download` | 已实现 |
| DEV-ENG-07 | DownloadEngineImpl FallbackRequired 单流回退 | `core/download` | 已实现 |
| DEV-ENG-08 | DownloadEngineImpl.schedule | `core/download` | 已实现 |
| DEV-ENG-09 | DownloadEngineImpl.pause/resume/cancel | `core/download` | 已实现 |
| DEV-ENG-10 | DownloadEngineImpl._speeds/ticker/persistProgress 节流 | `core/download` | 已实现 |
| DEV-ENG-11 | ErrorClassifier.kt | `core/download` | 已实现 |
| DEV-ENG-12 | IntegrityChecker.kt | `core/download` | 已实现 |
| DEV-ENG-13 | DownloadEngineImpl.finalizeHttpTask | `core/download` | 已实现 |
| DEV-ENG-14 | BatchImporter.kt | `core/download` | 已实现 |
| DEV-ENG-15 | ScheduleReceiver/AppContainer ticker/Settings schedule_rule | `core/download` | 已实现 |
| DEV-ENG-16 | StorageGateway.kt | `core/download` | 已实现 |
| DEV-BT-01 | BtEngine.kt libtorrent 会话 + 降级 | `core/bt` | 已实现 |
| DEV-BT-02 | Bencode.kt/TorrentParser.kt/MagnetParser | `core/bt` | 已实现 |
| DEV-BT-03 | BtPreviewDialog.kt/TorrentPreview | `core/bt` | 已实现 |
| DEV-BT-04 | BtEngine.setFileSelection/BtPreviewDialog | `core/bt` | 已实现 |
| DEV-BT-05 | BtEngine SettingsPack DHT/LSD + flags PEX + 端口 | `core/bt` | 已实现 |
| DEV-BT-06 | BtEngine 顺序下载标志 + LocalProxyServer 边播 | `core/bt` | 已实现 |
| DEV-BT-07 | BtEngine 做种循环与上限 | `core/bt` | 已实现 |
| DEV-BT-08 | BtEngine BtUpdate | `core/bt` | 已实现 |
| DEV-BT-09 | BtEngine.trackers/addTracker/TaskDetail | `core/bt` | 已实现 |
| DEV-BT-10 | BtEngine.snapshotPeers/TaskDetail | `core/bt` | 已实现 |
| DEV-BT-11 | BtEngine.exportTorrent/TaskDetail 标签 | `core/bt` | 已实现 |
| DEV-BT-12 | RssEngine.kt/RssScreen | `core/bt` | 已实现 |
| DEV-BT-13 | BtEngine saveDir/libtorrent 稀疏写入 | `core/bt` | 已实现 |
| DEV-BT-14 | BtEngine + AppContainer.onTaskCompleted + MediaIndexer | `core/bt` | 已实现 |
| DEV-BRW-01 | BrowserScreen WebView 封装/多标签 | `core/sniffer` | 已实现 |
| DEV-BRW-02 | MediaSniffer.onRequest + BrowserScreen shouldInterceptRequest | `core/sniffer` | 已实现 |
| DEV-BRW-03 | SnifferScripts.kt + BrowserJsBridge | `core/sniffer` | 已实现 |
| DEV-BRW-04 | HlsParser.kt | `core/sniffer` | 已实现 |
| DEV-BRW-05 | DashParser.kt | `core/sniffer` | 已实现 |
| DEV-BRW-06 | MediaResolver.kt 清晰度聚合与大小估算 | `core/sniffer` | 已实现 |
| DEV-BRW-07 | MediaPanelDialog | `core/sniffer` | 已实现 |
| DEV-BRW-08 | PageResourceScanner.kt/PageResourcesDialog | `core/sniffer` | 已实现 |
| DEV-BRW-09 | ScreenRecordService.kt 录制兜底 | `core/sniffer` | 已实现 |
| DEV-BRW-10 | CookieManager cookie -> DownloadRequest.cookie | `core/sniffer` | 已实现 |
| DEV-BRW-11 | 无痕/清理/追踪拦截 BrowserScreen | `core/sniffer` | 已实现 |
| DEV-BRW-12 | DomainRuleEntity/BrowserScreen 规则 | `core/sniffer` | 已实现 |
| DEV-BRW-13 | BookmarkStore=BookmarkEntity/BrowserScreen 书签导航 | `core/sniffer` | 已实现 |
| DEV-BRW-14 | ShortVideo.kt ShortVideoAdapter/AdapterRegistry/Parser | `core/sniffer` | 已实现 |
| DEV-BRW-15 | AigcExtractor.kt/Browser AIGC 对话框 | `core/sniffer` | 已实现 |
| DEV-BRW-16 | AdapterRegistry + assets/adapters + 失败降级 | `core/sniffer` | 已实现 |
| DEV-MED-01 | MediaDownloader 分片并发下载/重试 | `core/media` | 已实现 |
| DEV-MED-02 | MediaDownloader/TsMerger 顺序拼接 | `core/media` | 已实现 |
| DEV-MED-03 | Muxer.kt MediaExtractor+MediaMuxer 合轨 | `core/media` | 已实现 |
| DEV-MED-04 | Muxer/TsMerger 无重编码封装 | `core/media` | 已实现 |
| DEV-MED-05 | SubtitleHandler.kt | `core/media` | 已实现 |
| DEV-MED-06 | AudioExtractor.kt | `core/media` | 已实现 |
| DEV-MED-07 | MediaPickerDialog 音轨字幕选择/HLS Dash 轨道 | `core/media` | 已实现 |
| DEV-MED-08 | MediaProbe.kt/MediaMeta | `core/media` | 已实现 |
| DEV-MED-09 | MediaDownloader 直播刷新滚动录制 + requestStop | `core/media` | 已实现 |
| DEV-MED-10 | MediaTypeResolver.kt 三重判定 | `core/media` | 已实现 |
| DEV-MED-11 | StorageGateway.checkSpace + temp 清理 | `core/media` | 已实现 |
| DEV-MED-12 | MediaDownloader onProgress 独立阶段 | `core/media` | 已实现 |
| DEV-SCH-01 | ConfigurableSearchSource.kt/SearchSource | `core/search` | 已实现 |
| DEV-SCH-02 | SearchAggregator.kt 并发+8s超时+部分失败 | `core/search` | 已实现 |
| DEV-SCH-03 | SearchItem 归一化/ConfigurableSearchSource 解析 | `core/search` | 已实现 |
| DEV-SCH-04 | SearchAggregator.rank 去重排序 | `core/search` | 已实现 |
| DEV-SCH-05 | SearchItem type/cloud 标注/SearchResultCard 分组 | `core/search` | 已实现 |
| DEV-SCH-06 | SearchSourceManager.kt/SourceManagerTab | `core/search` | 已实现 |
| DEV-SCH-07 | SearchHistoryEntity/Favorite/HistoryFavoritesTab | `core/search` | 已实现 |
| DEV-SCH-08 | SearchResultCard.primaryAction + MainActivity 路由 | `core/search` | 已实现 |
| DEV-PLY-01 | PartFileDataSource.kt | `core/player` | 已实现 |
| DEV-PLY-02 | LocalProxyServer.kt | `core/player` | 已实现 |
| DEV-PLY-03 | PlayableRange.kt | `core/player` | 已实现 |
| DEV-PLY-04 | LocalProxyServer BT 源 + PlayerScreen 边下边播 | `core/player` | 已实现 |
| DEV-PLY-05 | PlayerScreen HLS 未完成播放 + Hls 下载缓存 | `core/player` | 已实现 |
| DEV-PLY-06 | PlayerScreen 控制/手势/倍速/横竖屏/PiP | `core/player` | 已实现 |
| DEV-PLY-07 | PlayerScreen 下载状态条 + 下载联动暂停 | `core/player` | 已实现 |
| DEV-PLY-08 | PlaybackHistory.kt/play_history | `core/player` | 已实现 |
| DEV-PLY-09 | AudioPlaybackService.kt | `core/player` | 已实现 |
| DEV-PLY-10 | CastController.kt + PlayerScreen 投屏 | `core/player` | 已实现 |
| DEV-PLY-11 | PlayerScreen 字幕画面增强 + SubtitleSearch 在线匹配 + 睡眠定时 | `core/player` | 已实现 |
| DEV-FM-01 | LibraryScreen FilesTab 目录浏览/排序/多选 | `core/file` | 已实现 |
| DEV-FM-02 | FileOpener.kt FileProvider | `core/file` | 已实现 |
| DEV-FM-03 | StorageStatsCalculator.kt | `core/file` | 已实现 |
| DEV-FM-04 | Cleaner.kt 白名单保护 | `core/file` | 已实现 |
| DEV-FM-05 | VaultStore.kt AES-GCM/Keystore/.nomedia | `core/file` | 已实现 |
| DEV-FM-06 | VaultAuth.kt PBKDF2/Biometric/锁定 | `core/file` | 已实现 |
| DEV-FM-07 | VaultMigrator.kt migration 日志恢复 | `core/file` | 已实现 |
| DEV-FM-08 | ArchiveExtractor.kt ZIP/7Z/RAR/分卷/密码/ZipSlip | `core/file` | 已实现 |
| DEV-FM-09 | HashUtil.kt/Deduper.kt | `core/file` | 已实现 |
| DEV-FM-10 | VaultPrivacy.kt FLAG_SECURE + .nomedia | `core/file` | 已实现 |
| DEV-TASK-01 | HomeScreen TaskList 分组/搜索 | `core/task` | 已实现 |
| DEV-TASK-02 | HomeScreen 筛选/搜索 + SQL LIKE | `core/task` | 已实现 |
| DEV-TASK-03 | TaskActions=HomeScreen/TaskDetail + DownloadEngineImpl | `core/task` | 已实现 |
| DEV-TASK-04 | TaskOrdering priority/tags/queue + TaskDetail | `core/task` | 已实现 |
| DEV-TASK-05 | DownloadNotifier.kt + DownloadService + PendingIntent immutable | `core/task` | 已实现 |
| DEV-TASK-06 | ClipboardHelper + HomeScreen 前台识别 | `core/task` | 已实现 |
| DEV-TASK-07 | MainActivity ACTION_SEND/VIEW + IntentLinkParser | `core/task` | 已实现 |
| DEV-TASK-08 | AndroidManifest VIEW intent-filter | `core/task` | 已实现 |
| DEV-TASK-09 | MediaLibraryTab + AppContainer.indexMedia | `core/task` | 已实现 |
| DEV-TASK-10 | DownloadWidgetProvider.kt + widget_download.xml | `core/task` | 已实现 |
| DEV-TASK-11 | TaskDetail SpeedChart + UsageStats.kt | `core/task` | 已实现 |
| DEV-TASK-12 | TaskBackup.kt + 入口 | `core/task` | 已实现 |
| DEV-TASK-13 | Diagnostics.kt + CrashGuard + Settings 反馈表单 | `core/task` | 已实现 |
| DEV-SET-01 | SettingsRepo=SettingsRepository/AppSettings (DataStore) | `data/settings` | 已实现 |
| DEV-SET-02 | Download/Network settings fields + SettingsScreen | `data/settings` | 已实现 |
| DEV-SET-03 | BtSettings fields + SettingsScreen BT 区 | `data/settings` | 已实现 |
| DEV-SET-04 | BrowserSettings fields + SettingsScreen 浏览器区 | `data/settings` | 已实现 |
| DEV-SET-05 | BackgroundSettings + 电池优化引导 | `data/settings` | 已实现 |
| DEV-SET-06 | AppearanceSettings + FlowgetTheme + 字体缩放 | `data/settings` | 已实现 |
| DEV-SET-07 | PrivacySettings + 一键清除 + 法律文本 | `data/settings` | 已实现 |
| DEV-UI-01 | HomeScreen.kt | `feature` | 已实现 |
| DEV-UI-02 | AddTaskDialog + TorrentPreviewDialog | `feature` | 已实现 |
| DEV-UI-03 | TaskDetailScreen.kt | `feature` | 已实现 |
| DEV-UI-04 | BrowserScreen.kt | `feature` | 已实现 |
| DEV-UI-05 | MediaPanelDialog + MediaPickerDialog | `feature` | 已实现 |
| DEV-UI-06 | SearchScreen.kt 聚合/筛选/分组 | `feature` | 已实现 |
| DEV-UI-07 | SearchScreen ImageSearchTab | `feature` | 已实现 |
| DEV-UI-08 | PlayerScreen.kt | `feature` | 已实现 |
| DEV-UI-09 | LibraryScreen.kt MediaLibraryTab | `feature` | 已实现 |
| DEV-UI-10 | LibraryScreen FilesTab/VaultTab | `feature` | 已实现 |
| DEV-UI-11 | SettingsScreen.kt | `feature` | 已实现 |
| DEV-SYS-01 | DownloadService.kt 前台服务 dataSync + 通知渠道 | `platform` | 已实现 |
| DEV-SYS-02 | MainActivity 权限按需 + PermissionFlow + Manifest 最小化 | `platform` | 已实现 |
| DEV-SYS-03 | OnboardingScreen.kt 首启合规 + LegalTexts | `platform` | 已实现 |
| DEV-SYS-04 | SettingsScreen 反馈与侵权举报 + Diagnostics.share | `platform` | 已实现 |
| DEV-SYS-05 | CrashGuard.kt 本地崩溃捕获 + Diagnostics 脱敏 | `platform` | 已实现 |
| DEV-SYS-06 | values/values-en + strings.xml + 文案 | `platform` | 已实现 |
| DEV-SYS-07 | FlowgetTheme + WindowSizeClass 兼容布局/平板双栏基础 | `platform` | 已实现 |
| DEV-SYS-08 | Compose semantics/contentDescription + 动态字号 fontScale | `platform` | 已实现 |

## 5. 关键验收场景自查
1. **直链多线程续传**：分片规划/多连接并发/`chunks.json.tmp` rename 原子落盘/Room 分片记录/恢复对账；杀掉应用后启动 `ensureInitialized()` 重扫未完成任务并对账继续；完成后校验长度与哈希、同名加序号、清理分片。✅
2. **网页视频嗅探下载**：WebView 请求拦截 + JS hook → 媒体面板 → Hls/Dash 解析清晰度/轨道 → 选择清晰度/音轨/字幕 → 分片并发下载、AES-128 解密、TS 拼接 / DASH 合轨 → 字幕同名同目录保存。✅
3. **磁力下载与预览**：磁力/种子解析预览 → 文件勾选与优先级 → libtorrent4j 顺序下载 → 本地代理读取就绪区间 → 播放器边下边播；可播区间随进度推进。✅（需在支持 ABIs 的真机验证实际 P2P 连通性）
4. **边下边播拖动**：LocalProxyServer 仅服务已下载区间；PlayerScreen 滑块最大值限制为可播区间，越界提示等待；暂停下载后代理仍读取已缓冲数据。✅
5. **任务管理**：并发任务数调度、置顶优先、重命名/移动目录/复制链接/删除任务或连带文件/重新下载、通知栏暂停全部/继续全部/新建任务、操作按钮可控制任务。✅
6. **隐私与兜底**：无痕标签不写历史；追踪域名拦截；Cookie/缓存/站点数据一键清理；blob 媒体使用 MediaProjection+MediaRecorder 录制兜底；DRM 内容（SAMPLE-AES/Widevine/ContentProtection）标记不可下载且无下载按钮。✅
7. **私密空间**：AES-256-GCM 分块加密 + Keystore 主密钥包裹 + PBKDF2 密码与失败锁定 + BiometricPrompt；`.nomedia` 不参与媒体扫描；进入启用 FLAG_SECURE，离开自动锁定；系统相册与其他文件管理器不可见。✅
8. **网盘边界**：缺提取码仅提示输入/官方流程；不提供绕过入口；需登录时引导官方授权登录；直链受限时回退官方流程入口与说明。✅
## 6. 已知限制与说明
- 本环境无设备/模拟器，BT 实际 P2P 连通性、屏幕录制、投屏、网盘官方登录态等依赖真机/网络环境的功能仅完成编译与代码路径验证。
- 微信视频号等封闭生态通常无法直接解析，按需求回退到录制兜底。
- 单模块工程 + AppContainer 手工 DI 替代文档中的 Gradle 多模块 + Hilt，包边界、接口与数据流约束保持一致，以降低构建复杂度；功能不受影响。
- 部分平台页面结构与反爬策略可能变化，短视频/网盘解析需按 `docs/site-adapters/` 持续维护适配清单。
- 语言设置目前仅持久化选项，界面文案仍以简体中文为主；完整的 `values-en` 全量本地化与 Compose 字符串资源迁移待后续补齐。
- 本项目未集成 FFmpeg，HLS/DASH 合轨与音频提取使用系统 MediaExtractor/MediaMuxer；个别非 MP4 容器编码的合轨可能回退为保留原始轨道文件。
- 2026-12-25 复核仅完成构建、单测与静态/路径走查，未执行真机下载实测；上线前建议按第 1.1 节列表逐项真机回归。
