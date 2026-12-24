# 汇流 Flowget 技术实现说明

## 1. 工程结构
- 单一 `:app` 模块，包结构严格对齐技术文档分层：
  - `com.flowget.app.core.common`：FlowResult、ErrorCode、Formatters、FLog、Redactor、AppClock、FeatureFlags、IdGenerator
  - `core.network`：HttpClientFactory、RangeProbe、RequestDecorator、BandwidthLimiter、NetworkMonitor、RetryPolicy
  - `core.download`：ChunkPlanner、ResumeCoordinator、DownloadEngineImpl、DownloadService、FtpDownloader、BatchImporter、StorageGateway、ErrorClassifier、IntegrityChecker、ScheduleReceiver
  - `core.bt`：Bencode、TorrentParser、MagnetParser、BtEngine（libtorrent4j）、RssEngine
  - `core.sniffer`：MediaSniffer、MediaResolver、HlsParser、DashParser、ShortVideoParser/AdapterRegistry、AigcExtractor、MediaAggregator 逻辑
  - `core.media`：MediaDownloader（HLS/DASH 分片下载/合并/字幕/直播录制）、TsMerger、Muxer、AudioExtractor、SubtitleHandler、MediaProbe、MediaTypeResolver、ScreenRecordService
  - `core.search`：ConfigurableSearchSource、SearchAggregator、SearchSourceManager、ImageSearchEngine
  - `core.player`：LocalProxyServer、PlayableRange、PartFileDataSource、PlaybackHistory、AudioPlaybackService、CastController、SubtitleSearch
  - `core.file`：FileOpener、StorageStatsCalculator、Cleaner、HashUtil、Deduper、VaultStore/VaultAuth/VaultMigrator、ArchiveExtractor
  - `core.netdisk`：NetdiskRecognizer、NetdiskAuthStore（Keystore AES-GCM）、NetdiskService
  - `core.task`：DownloadNotifier、ActionReceiver、ClipboardHelper、IntentLinkParser、DownloadWidgetProvider、TaskBackup、UsageStats、Diagnostics、CrashGuard
  - `data.db`：Room 21 张表（task/task_chunk/bt_file/bt_peer/media_item/play_history/search_source/search_history/search_favorite/domain_rule/rss_feed/rss_item/vault_entry/vault_migration/usage_stat/tag/bookmark/browser_history/schedule_rule/image_search_cache/diagnostic_log）
  - `data.settings`：DataStore SettingsRepository（全部设置项集中定义）
  - `feature.*`：task、browser、search、player、files、settings Compose 页面
- 依赖注入使用 `AppContainer` 手工装配（单例进程内共享），保持接口边界与测试可控性，避免 Hilt 注解处理开销；功能与接口约束等价。
- 所有跨模块交互通过接口（DownloadEngine、SearchSource、PlaybackSource、MediaTaskHandler、BtTaskHandler）与不可变数据类/Flow 完成。

## 2. 关键实现
- **直链引擎**：HEAD + Range 探测；分片大小 `max(512KB, total/(threads*4))` 上限 64MB；每分片独立协程与 RandomAccessFile 指定偏移写入；`chunks.json.tmp` + rename 原子落盘 + Room 每秒落盘；恢复时与 data.part 实际长度对账；Range 返回 200 时自动切换单流并重置分片；令牌桶全局限速 + 单任务限速；失败按 ErrorClassifier 分类并指数退避重试；完成校验长度/哈希后同名加序号原子移动并清理临时分片。
- **BT 引擎**：libtorrent4j（MIT）内嵌 libtorrent 原生库；支持 .torrent bencode 解析、magnet 解析与元数据获取、DHT/PEX/LPD、文件选择与优先级、顺序下载、做种开关/分享率/时长/上传限速、Tracker 添加、Peer 快照、种子导出、HTTP/SOCKS 代理配置。原生库缺失时降级返回 BT_ENGINE_UNAVAILABLE 提示。
- **嗅探与流媒体**：WebView `shouldInterceptRequest` + JS 注入 hook XHR/fetch/createObjectURL/MediaSource；HlsParser 完整解析主/媒体清单、多码率、AES-128 密钥与 IV、EXT-X-MAP、字幕/音轨、DRM 标记；DashParser 解析 MPD/SegmentTemplate/SegmentTemplate Timeline/SegmentList/音视频/字幕轨道与 ContentProtection；MediaResolver 聚合清晰度并估算大小；MediaDownloader 4 并发分片、单分片重试、AES-128 合法解密、TS 顺序拼接、DASH 音视频使用 MediaExtractor+MediaMuxer 无重编码合轨、纯音频导出 m4a、字幕保存、直播流滚动录制与停止保存。
- **边下边播**：LocalProxyServer 仅绑定 127.0.0.1 随机端口 + token 校验，支持 HEAD/Range 206，未下载区间触发等待（最多 10s 后 503）；PlayableRange 依据分片连续位图计算可播区间；ExoPlayer 通过代理播放 `.part` / BT 文件 / 已完成文件，自定义手势、倍速、字幕、投屏、后台音频、睡眠定时、PiP。
- **私密空间**：Android Keystore AES-256 主密钥包裹随机数据密钥；文件 4MB 分块 AES-256-GCM（每块随机 IV 存前缀），PBKDF2WithHmacSHA256 12 万次校验密码并带失败锁定；迁移先写 migration 日志与临时文件再原子 rename，断电可恢复；`.nomedia` + FLAG_SECURE + 退出自动锁定。
- **合规**：DRM/受保护内容标记不可下载；网盘不绕过提取码/登录/限速；搜索源默认留空由用户自行添加；不集成广告/追踪 SDK。

## 3. 界面设计
- 全局采用 Apple iOS 系统视觉规范：系统分组背景 `#F2F2F7` / 深色 `#000000`，卡片 `#FFFFFF` / `#1C1C1E`，系统蓝 `#007AFF`、绿 `#34C759`、红 `#FF3B30`；大标题、居中导航栏、分组 Inset 列表、圆角 14dp 卡片、0.5dp 细分隔线、iOS 风格开关与分段控制器、悬浮胶囊底部 Tab 栏（含阴影、半透明材质与选中胶囊高亮）。
- 设置页按 iOS「设置」App 重排：顶部大标题 + 灰色搜索框，彩色圆角图标、右侧值 + chevron、分组脚注说明、危险操作红色强调。

## 4. 已知平台限制
- 微信视频号等封闭生态可能因页面结构/风控变化解析失败，应用按需求提供明确原因并回退到浏览器嗅探或屏幕录制兜底。
- 不同网盘分享页直链受官方登录态与防盗链限制，仅在用户授权且官方页面公开可读时接管，否则引导官方通道。
- 未在真实 Android 设备上执行仪器/UI 测试（本环境无模拟器/设备）；已通过 Kotlin 编译、单元测试、Debug/Release APK 构建验证。
