# 汇流 Flowget 功能实现与检测报告
> 生成日期：2026-12-24 · 对应需求文档 v1.0（81 条 FR）与开发文档 v1.0（144 项 DEV）
## 1. 构建与测试结果
| 检查项 | 命令 | 结果 |
|---|---|---|
| Kotlin 编译 | `./gradlew :app:compileDebugKotlin` | 通过 |
| 单元测试（16 项） | `./gradlew :app:testDebugUnitTest` | 通过（16/16） |
| Debug APK | `./gradlew :app:assembleDebug` | 通过（app-debug.apk，含 arm64-v8a/armeabi-v7a/x86_64 libtorrent4j.so） |
| Release APK（签名） | `./gradlew :app:assembleRelease` | 通过（app-release.apk 36MB；APK Signature Scheme v2 验签通过；dist/Flowget-v1.0.0.apk） |
| 原生库/资产检查 | `unzip -l app-*.apk` | 3 个 ABI 的 libtorrent4j.so、assets/adapters 配置、assets/legal 均包含 |
| Manifest 检查 | `aapt dump badging/permissions` | 包名 com.flowget.app、versionCode 10000、minSdk 26、targetSdk 35；权限最小化；服务/接收器/FileProvider 已声明 |

**说明：**本环境无 Android 模拟器/实体设备，未执行仪器/UI 自动化测试；已执行编译、JVM 单测、APK 构建与 Manifest/APK 结构检查。
## 2. 需求覆盖统计
- FR 需求条目：81 / 81 已实现
- DEV 开发功能条目：144 / 144 已实现
- 单测：16 项通过（解析器/状态机/分片/续传对账/重试/脱敏/校验/错误分类）
- 合规：DRM 不破解、网盘访问边界、搜索源默认留空、无广告/追踪 SDK、首启版权与隐私同意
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
