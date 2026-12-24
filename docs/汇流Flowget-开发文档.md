# 汇流 Flowget 开发文档（技术设计与工程规范）

| 项目 | 内容 |
|---|---|
| 产品名 | 汇流 / Flowget |
| 代码仓库 | `flowget`（单仓多模块，Gradle Multi-Module） |
| 应用包名 | `com.flowget.app` |
| 最低版本 | Android 8.0（API 26），targetSdk 跟随最新稳定版 |
| 主语言 | Kotlin（JDK 17 工具链） |
| 文档版本 | v1.0 |
| 最近更新 | 2026-12-24 |
| 对应需求文档 | 《汇流Flowget-产品需求文档.md》 |

> 本文档面向客户端研发、测试与发布，覆盖技术选型、模块划分、逐项开发功能清单、关键技术方案、数据模型、工程规范（代码 / Git / 版本 / 依赖 / 日志 / 错误码 / 测试 / 安全 / 合规 / 发布）、质量基线与交付物。
> 需求编号（FR-xxx）与本文档开发功能编号（DEV-xxx）一一对应，便于需求—实现—测试三方追溯。

---

## 1. 技术选型

### 1.1 基础技术栈

| 层面 | 选型 | 版本策略 | 选型理由与说明 |
|---|---|---|---|
| 语言 | Kotlin | 跟随最新稳定版 | 官方主推，协程原生支持，空安全 |
| UI | Jetpack Compose + Material 3 | 随 BOM 统一 | 声明式 UI，适配深色模式、平板与折叠屏成本低 |
| 架构 | MVVM + 单向数据流（UDF） | — | 官方推荐架构，ViewModel + StateFlow 驱动 UI |
| 依赖注入 | Hilt | 最新稳定版 | 官方方案，编译期校验，多模块支持好 |
| 异步 | 协程 + Flow / StateFlow | — | 结构化并发，可取消，避免回调地狱 |
| 本地库 | Room（结构化数据）+ DataStore（配置）+ 文件系统（分片） | — | Room 支持事务与迁移；DataStore 替代 SharedPreferences |
| 网络 | OkHttp + 自定义 Range 分段调度 | — | 需精细控制连接、超时、代理与分片；Retrofit 仅用于外部 API |
| 播放 | AndroidX Media3（ExoPlayer + 自定义 DataSource） | — | 支持 HLS/DASH、自定义数据源实现边下边播 |
| 浏览器内核 | 系统 WebView（拦截 + JS 注入） | — | 体积可控；部分站点需配合自定义 UA |
| 音视频合并 | FFmpeg（LGPL 构建，动态库加载）或 Media3 Transformer | — | 用于 DASH 音视频合并、纯音频提取；**许可证须严格遵守** |
| BT 协议栈 | libtorrent（Rasterbar）/ jlibtorrent 封装 | 版本锁定 | 完整 DHT/PEX/LPD、顺序下载、做种控制；**许可证须先核实（BSD/GPL 差异直接决定能否闭源）** |
| 压缩解压 | 自研 + 开源库（ZIP 用 java.util.zip，7z/rar 用 Apache-2.0 或注意许可的库） | — | 分卷解压需自研控制 |
| 图片加载 | Coil | — | Compose 原生支持，体积小 |
| 加密 | Android Keystore + AES-GCM（Tink 可选） | — | 私密空间、登录态存储 |
| 测试 | JUnit5 / Kotest + MockK + Turbine + Compose UI Test + Macrobenchmark | — | 单元、协程流、UI、性能四层 |
| 构建 | Gradle Kotlin DSL + Version Catalog + Convention Plugins | — | 统一依赖版本与模块配置 |
| CI/CD | GitHub Actions（构建、静态检查、测试、签名、发布） | — | 与仓库同源，成本低 |

### 1.2 不引入的组件（硬约束）

- 不集成任何第三方广告 SDK、行为追踪 SDK、社交登录 SDK。
- 不集成会读取通讯录、短信、通话记录、精确位置的能力。
- 崩溃与质量上报不得使用默认采集 IMEI/AndroidID/剪贴板的 SDK；如需上报，用自建接口 + 用户授权开关。

---

## 2. 总体架构

### 2.1 分层

```
┌──────────────────────────────────────────────────────────┐
│  :app            壳工程：Application、导航、DI 装配、启动    │
├──────────────────────────────────────────────────────────┤
│  :feature:*      UI 层（Compose 屏 + ViewModel）            │
│  task / browser / search / player / files / settings /     │
│  private-space                                             │
├──────────────────────────────────────────────────────────┤
│  :domain         用例层：TaskUseCase、SniffUseCase 等        │
│                  （纯 Kotlin，无 Android 依赖，可单测）       │
├──────────────────────────────────────────────────────────┤
│  :data           仓储层：Room DAO / DataStore / 文件仓库      │
├──────────────────────────────────────────────────────────┤
│  :core:*         能力层                                    │
│  core-common  core-network  core-download  core-bt          │
│  core-sniffer core-media(core-parser)  core-player          │
│  core-file    core-security core-ui  core-test              │
└──────────────────────────────────────────────────────────┘
```

**依赖规则（强制）：**

1. `domain` 不依赖任何 Android 框架类，只依赖 `core-common` 的纯 Kotlin 模型。
2. `feature` 只能依赖 `domain` 与 `core-ui`，不得直接依赖 `core-download` / `core-bt` 的实现类。
3. `core-*` 之间只允许单向依赖：`common ← network ← download ← bt`，禁止环形依赖。
4. 跨模块通信使用接口 + Hilt 绑定，禁止模块间直接引用实现类。

### 2.2 数据流

```
UI(Compose) ──事件──▶ ViewModel ──调用──▶ UseCase ──▶ Repository
    ▲                                                      │
    └────── StateFlow<UiState> ◀── Flow ◀── Room / Engine 状态 ◀┘
```

引擎（下载 / BT）为**单例前台服务**持有，UI 只订阅其状态流，保证进程内唯一调度器，避免多处并发写同一任务。

### 2.3 进程与服务

| 组件 | 职责 | 说明 |
|---|---|---|
| `DownloadService` | 前台服务，持有下载调度器 | Foreground Service + 常驻通知，Android 14 需声明 `dataSync` 类型 |
| `BtSessionService` | BT 会话宿主（可与上者合并） | 做种、连接管理；可独立进程隔离崩溃风险 |
| `PlayerService` | 后台音频播放 | Media3 `MediaSessionService` |
| `SnifferProxy` | 嗅探请求拦截 | 运行于浏览器模块内部，不常驻 |

---

## 3. 模块划分与开发功能清单

> 编号规则：`DEV-模块-序号`；每个模块内的条目按「技术依赖顺序」排列，**仅表示技术前置关系，不代表分期交付**。优先级与需求文档一致（P0/P1/P2）。

### 3.1 core-common 基础库（10 项）

| 编号 | 开发功能 | 实现要点 | 关键产物 | 优先级 |
|---|---|---|---|---|
| DEV-COM-01 | 统一结果与错误模型 | `FlowResult<T>` 密封类，成功/失败/取消三态；错误携带 `ErrorCode` + 可读文案 + 可操作项 | `ErrorCode.kt` | P0 |
| DEV-COM-02 | 全局错误码表 | 分模块段位：ENG 1xxx、BT 2xxx、BRW 3xxx、NET 4xxx、PLY 5xxx、FM 6xxx、TASK 7xxx、SYS 9xxx | `ErrorCodes.kt` | P0 |
| DEV-COM-03 | 单位与格式化工具 | 字节/速率/时长/剩余时间格式化，国际化文案剥离 | `Formatters.kt` | P0 |
| DEV-COM-04 | 日志门面 | 分级（V/D/I/W/E）、按模块打 tag、Debug 落文件、Release 只保留 W/E | `FLog.kt` | P0 |
| DEV-COM-05 | 脱敏工具 | URL 中 token/cookie/签名参数脱敏后再落日志 | `Redactor.kt` | P0 |
| DEV-COM-06 | 时间与时钟抽象 | 可注入 `Clock`，便于定时任务与测试 | `AppClock.kt` | P1 |
| DEV-COM-07 | 通用扩展 | Flow 防抖/节流、Result 组合、字符串安全截断 | `Ext.kt` | P1 |
| DEV-COM-08 | 特性开关 | 内置 `FeatureFlags`，本地配置，用于站点适配与降级开关 | `FeatureFlags.kt` | P1 |
| DEV-COM-09 | 任务 ID 生成 | ULID/UUIDv7，保证时间有序、可排序 | `IdGenerator.kt` | P0 |
| DEV-COM-10 | 单测基座 | 主调度器替换规则、Coroutine 测试工具 | `core-test` | P0 |

### 3.2 core-network 网络基础（8 项）

| 编号 | 开发功能 | 实现要点 | 关键产物 | 优先级 |
|---|---|---|---|---|
| DEV-NET-01 | OkHttp 客户端工厂 | 连接池复用、超时分级（连接/读/写）、重定向上限、UA 可配 | `HttpClientFactory` | P0 |
| DEV-NET-02 | Range 能力探测 | `HEAD` + `Range: bytes=0-0` 探测 `Accept-Ranges`、`Content-Length`、ETag/Last-Modified | `RangeProbe` | P0 |
| DEV-NET-03 | 请求头与 Cookie 注入 | 支持 Referer、自定义 Header、任务级 Cookie、浏览器会话 Cookie 复用 | `RequestDecorator` | P0 |
| DEV-NET-04 | 代理支持 | HTTP/SOCKS5 代理，全局与任务级；代理不可用快速失败 | `ProxyProvider` | P2 |
| DEV-NET-05 | 限速器 | 令牌桶实现，全局共享 + 单任务独立额度，按 Wi-Fi/移动网络切换策略 | `BandwidthLimiter` | P1 |
| DEV-NET-06 | 网络状态监听 | ConnectivityManager 回调，区分 Wi-Fi/蜂窝/无网，驱动暂停与恢复 | `NetworkMonitor` | P0 |
| DEV-NET-07 | 重试策略 | 指数退避 + 抖动，可配次数/间隔；区分可重试与不可重试错误 | `RetryPolicy` | P0 |
| DEV-NET-08 | 证书与明文策略 | 网络安全配置：默认禁明文 HTTP（用户可对单站放行）、不全局信任用户证书 | `network_security_config.xml` | P1 |

### 3.3 core-download 下载引擎（16 项）

| 编号 | 开发功能 | 实现要点 | 关键产物 | 优先级 |
|---|---|---|---|---|
| DEV-ENG-01 | 任务模型与状态机 | 状态：排队/连接/下载/暂停/合并/校验/完成/失败/删除；禁止非法跃迁，状态变更单点收敛 | `DownloadTask` `TaskStateMachine` | P0 |
| DEV-ENG-02 | 任务入库与恢复 | Room 持久化任务元数据；进程启动时扫描未完成态并恢复 | `TaskRepository` | P0 |
| DEV-ENG-03 | 分片规划器 | 依据 `Content-Length` 与线程数均分区间；无法获取长度时降级单流；支持超大文件（>4GB）长整型 | `ChunkPlanner` | P0 |
| DEV-ENG-04 | 分片文件布局 | 每任务独立目录：`data.part`（稀疏文件）+ `chunks.json`（分片进度）+ `meta.json`；写入 fsync 时机控制 | `PartFileWriter` | P0 |
| DEV-ENG-05 | 多连接并发下载 | 每分片一个协程 + 独立连接；连接失败仅重试该分片 | `ChunkDownloader` | P0 |
| DEV-ENG-06 | 断点续传 | 分片记录原子落盘（先写临时文件再 rename）；恢复时校验已写偏移与实际文件长度 | `ResumeCoordinator` | P0 |
| DEV-ENG-07 | 单流回退 | 服务器不支持 Range / 返回 200 时自动切单线程顺序写，并清理分片规划 | `FallbackHandler` | P0 |
| DEV-ENG-08 | 队列与并发调度 | 全局信号量控制同任务数；FIFO + 置顶；公平调度避免饿死 | `TaskScheduler` | P0 |
| DEV-ENG-09 | 暂停/继续/取消 | 协程取消 + 连接关闭 + 进度刷盘；取消可选择是否保留分片 | `TaskController` | P0 |
| DEV-ENG-10 | 进度聚合与限流刷新 | 分片进度合并为任务进度，UI 刷新不超过 4Hz，通知不超过 1Hz | `ProgressAggregator` | P0 |
| DEV-ENG-11 | 失败分类与自愈 | 映射 HTTP 码/异常到 ErrorCode；503/超时重试，401/403 提示鉴权，404 判资源失效 | `ErrorClassifier` | P1 |
| DEV-ENG-12 | 完整性校验 | 结束后校验长度；可选 MD5/SHA-256，流式计算避免大内存 | `IntegrityChecker` | P1 |
| DEV-ENG-13 | 完成后处理 | 分片合并、临时文件清理、原子重命名到目标目录、同名加序号、触发通知与队列推进 | `CompletionHandler` | P0 |
| DEV-ENG-14 | 批量导入 | 多行文本/文件解析、URL 规范化、去重、并发受限的元信息探测 | `BatchImporter` | P1 |
| DEV-ENG-15 | 定时与带宽计划 | WorkManager + AlarmManager（精确场景），按时段切换「开始/暂停/限速档」；可手动覆盖 | `ScheduleManager` | P2 |
| DEV-ENG-16 | 存储与权限 | SAF / MediaStore 落盘；SD 卡写入；剩余空间预检（所需 > 可用时提前失败） | `StorageGateway` | P0 |

### 3.4 core-bt BT / 磁力（14 项）

| 编号 | 开发功能 | 实现要点 | 关键产物 | 优先级 |
|---|---|---|---|---|
| DEV-BT-01 | BT 引擎接入与生命周期 | 引擎单例、JNI 加载失败降级提示、异常隔离（独立进程可选） | `BtEngine` | P0 |
| DEV-BT-02 | 种子/磁力解析 | `.torrent` 解析（bencode）、magnet 解析（xt/dn/tr）、Info Hash 校验 | `TorrentParser` | P0 |
| DEV-BT-03 | 添加任务前预览 | 展示文件列表、单文件大小、总大小、健康度（seed/peer）后再确认 | `TorrentPreview` | P0 |
| DEV-BT-04 | 文件选择与优先级 | 勾选下载文件，设置 skip/low/normal/high 优先级 | `FileSelector` | P0 |
| DEV-BT-05 | DHT / PEX / LPD | 开关控制，DHT 引导节点内置与本地缓存，端口可配 | `DhtConfig` | P0 |
| DEV-BT-06 | 顺序下载 | 按文件顺序请求分片，供预览；可与「优先下载首尾字节」策略叠加 | `SequentialDownloader` | P0 |
| DEV-BT-07 | 做种与上传控制 | 做种开关、上传限速、比率上限、时长上限、自动停止 | `SeedingPolicy` | P1 |
| DEV-BT-08 | 任务信息采集 | 速率、进度、peer/seed 数、已上传/下载量、剩余时间，1Hz 采样 | `BtStatsCollector` | P1 |
| DEV-BT-09 | Tracker 管理 | 列表查看、手动追加、连接状态、加密偏好、端口映射检测 | `TrackerManager` | P2 |
| DEV-BT-10 | Peer 详情 | 节点 IP/国家/客户端/速率/来源（DHT/PEX/Tracker） | `PeerInspector` | P2 |
| DEV-BT-11 | 种子导出与标签 | 磁力任务导出 `.torrent`；标签增删改与筛选 | `TorrentExporter` | P2 |
| DEV-BT-12 | RSS 订阅 | 订阅源管理、解析、规则匹配（关键词/正则/大小）、自动入队、去重 | `RssEngine` | P2 |
| DEV-BT-13 | 磁盘与预分配 | 稀疏文件或预分配可选；写入队列与抖动的磁盘保护 | `BtStorage` | P1 |
| DEV-BT-14 | 与下载引擎协同 | BT 完成文件进入统一任务中心与媒体库；BT 顺序下载供播放器读就绪分片 | `BtBridge` | P0 |

### 3.5 core-sniffer 浏览器与嗅探（16 项）

| 编号 | 开发功能 | 实现要点 | 关键产物 | 优先级 |
|---|---|---|---|---|
| DEV-BRW-01 | 浏览器容器 | WebView 封装（多 Tab 实例复用）、前进后退、刷新、UA 切换、下载监听 | `BrowserView` | P0 |
| DEV-BRW-02 | 请求拦截嗅探 | `shouldInterceptRequest` 捕获 URL/Header/Content-Type；按扩展名与 MIME 判定媒体 | `SniffInterceptor` | P0 |
| DEV-BRW-03 | JS 注入钩子 | 页面注入脚本 hook `XMLHttpRequest`、`fetch`、`MediaSource`、`URL.createObjectURL`，回传 blob/m3u8 线索 | `JsBridge` | P0 |
| DEV-BRW-04 | m3u8 解析 | 主清单/媒体清单、多码率变体、EXT-X-KEY（AES-128 合法解密）、EXT-X-MAP 初始化段、字幕轨道 | `HlsParser` | P0 |
| DEV-BRW-05 | mpd 解析 | 时段/模板（SegmentTemplate）、多 Representation、音视频分离轨道、字幕 | `DashParser` | P0 |
| DEV-BRW-06 | 清晰度聚合 | 同源多码率合并为一条媒体多项清晰度，预估大小（时长 × 码率） | `MediaAggregator` | P0 |
| DEV-BRW-07 | 媒体面板 UI | 页面内浮层列出媒体（格式/清晰度/大小），支持筛选与下载按钮 | `MediaPanel` | P1 |
| DEV-BRW-08 | 页面资源清单 | 解析图片/音频/文档链接，按类型分组、批量选择、去重 | `PageResourceScanner` | P1 |
| DEV-BRW-09 | 录制兜底 | 无法解析直链时捕获 `MediaSource` 缓冲数据或屏幕采集，落盘为可播放文件 | `RecordFallback` | P1 |
| DEV-BRW-10 | 登录态继承 | 读取站内 Cookie（受作用域限制），注入下载请求；不上送任何第三方 | `CookieBridge` | P1 |
| DEV-BRW-11 | 无痕与数据清理 | 无痕 Tab 独立 CookieManager；一键清缓存/站点数据；追踪参数与第三方域拦截清单 | `PrivacyManager` | P1 |
| DEV-BRW-12 | 域名接管规则 | 按域名配置自动/手动接管、跳过、静默下载；规则持久化与冲突优先序 | `DomainRules` | P2 |
| DEV-BRW-13 | 书签与导航 | 书签 CRUD、常用站导航、地址栏智能识别（URL vs 关键词） | `BookmarkStore` | P2 |
| DEV-BRW-14 | 短视频链接解析 | 分享文案提取 URL、短链跳转追踪、平台适配器插件化（接口 + 实现分离） | `ShortVideoAdapter` | P1 |
| DEV-BRW-15 | AIGC 产物下载 | 识别生成页媒体资源，取原画质地址，按类型入媒体库 | `AigcExtractor` | P1 |
| DEV-BRW-16 | 平台适配降级 | 适配器失败自动回退嗅探/录制；适配清单版本化、可远端更新（走本地配置文件） | `AdapterRegistry` | P1 |

### 3.6 core-media 媒体处理（12 项）

| 编号 | 开发功能 | 实现要点 | 关键产物 | 优先级 |
|---|---|---|---|---|
| DEV-MED-01 | 分片下载调度 | ts/m4s 分片并发下载（默认 4 并发）、失败单分片重试、乱序完成按序落盘 | `SegmentDownloader` | P0 |
| DEV-MED-02 | ts 合并 | 二进制顺序拼接，校验首尾；处理 EXT-X-DISCONTINUITY | `TsMerger` | P0 |
| DEV-MED-03 | DASH 音视频合并 | ffmpeg/Media3 封装，时长对齐，输出 mp4 | `Muxer` | P0 |
| DEV-MED-04 | 容器转换 | 必要时 ts → mp4 重封装（不重编码优先） | `Remuxer` | P1 |
| DEV-MED-05 | 字幕处理 | VTT/SRT 下载、格式互转、与媒体同名同目录 | `SubtitleHandler` | P1 |
| DEV-MED-06 | 音轨提取 | 仅导出音轨（mp3/m4a/aac），选择轨道 | `AudioExtractor` | P1 |
| DEV-MED-07 | 多音轨/多字幕选择 | 解析轨道清单，供下载前勾选 | `TrackSelector` | P1 |
| DEV-MED-08 | 媒体元信息读取 | 时长、分辨率、码率、编码，供清晰度展示与预估大小 | `MediaProbe` | P1 |
| DEV-MED-09 | 直播录制合并 | 录制中分片滚动落盘，停止后合成单文件 | `LiveRecorder` | P2 |
| DEV-MED-10 | 媒体类型识别 | MIME + 扩展名 + 魔数三重判定，决定入库归类 | `MediaTypeResolver` | P1 |
| DEV-MED-11 | 大文件安全处理 | 流式处理、临时空间预检、失败可清理残留 | `MediaTempSpace` | P1 |
| DEV-MED-12 | 处理进度上报 | 合并/转封装阶段独立进度，与下载进度分开显示 | `ProcessProgress` | P1 |

### 3.7 core-search 全网检索（8 项）

| 编号 | 开发功能 | 实现要点 | 关键产物 | 优先级 |
|---|---|---|---|---|
| DEV-SCH-01 | 检索源插件框架 | `SearchSource` 接口（search/detail/parse），每个源独立实现，可配置启停 | `SearchSource` | P1 |
| DEV-SCH-02 | 并发聚合与超时 | 多源并发、单源超时 8s、部分失败不影响整体 | `SearchAggregator` | P1 |
| DEV-SCH-03 | 结果归一化 | 统一为 `SearchItem(type, title, size, seeds, time, source, entry)` | `SearchNormalizer` | P1 |
| DEV-SCH-04 | 去重与排序 | 按 Info Hash / URL 指纹去重；相关度、大小、做种数排序 | `ResultRanker` | P1 |
| DEV-SCH-05 | 来源分组与标注 | 直链/BT/网页媒体/网盘分组；网盘标注提取码与限制状态 | `SourceGrouper` | P1 |
| DEV-SCH-06 | 源管理界面 | 增删改查、导入导出源配置、默认源留空并给出引导 | `SourceManager` | P1 |
| DEV-SCH-07 | 历史与收藏 | 本地历史（可清空）、收藏源与收藏页 | `SearchHistoryStore` | P2 |
| DEV-SCH-08 | 结果直达下载 | 结果点击进入对应流程：直链入队、磁力入 BT、网盘入解析、网页开浏览器 | `ResultRouter` | P1 |

### 3.8 core-player 播放与边下边播（11 项）

| 编号 | 开发功能 | 实现要点 | 关键产物 | 优先级 |
|---|---|---|---|---|
| DEV-PLY-01 | 自定义 DataSource | 实现「已下载区间可读、未下载区间返回阻塞/等待」的数据源，供 ExoPlayer 读取 `.part` | `PartFileDataSource` | P0 |
| DEV-PLY-02 | 本地代理服务 | 播放器通过 `127.0.0.1` 代理访问任务文件，支持 Range 与背压；仅绑定回环地址 | `LocalProxyServer` | P0 |
| DEV-PLY-03 | 可播区间计算 | 依据分片位图计算连续可读区间，驱动进度条可拖动范围 | `PlayableRange` | P0 |
| DEV-PLY-04 | BT 顺序预览 | 读就绪分片映射为可播区间，与 BT 引擎实时同步 | `BtPreviewSource` | P0 |
| DEV-PLY-05 | HLS 边下边播 | 已缓存分片直接服务，未缓存触发优先下载 | `HlsPlaybackBridge` | P1 |
| DEV-PLY-06 | 播放器 UI 与控制 | 播放/暂停、拖动、倍速、手势（音量/亮度/进度）、横竖屏、小窗 | `PlayerScreen` | P1 |
| DEV-PLY-07 | 播放与下载联动 | 展示下载速度/进度/剩余缓冲；暂停下载仍播完缓冲 | `PlaybackStatusBinder` | P1 |
| DEV-PLY-08 | 播放历史与续播 | 位置持久化（每 5s 或暂停时），可清除 | `PlaybackHistory` | P1 |
| DEV-PLY-09 | 后台音频 | Media3 MediaSessionService + 通知控制，音频焦点处理 | `AudioPlaybackService` | P1 |
| DEV-PLY-10 | 投屏 | DLNA 发现与推送（P2），失败回退本地播放 | `CastController` | P2 |
| DEV-PLY-11 | 字幕与画面 | 外挂字幕加载、样式调节、旋转/比例/镜像、睡眠定时 | `SubtitleController` | P2 |

### 3.9 core-file 文件管理与私密空间（10 项）

| 编号 | 开发功能 | 实现要点 | 关键产物 | 优先级 |
|---|---|---|---|---|
| DEV-FM-01 | 目录浏览 | 自研文件浏览器（只读下载目录 + 授权目录），列表/网格、排序、多选 | `FileBrowser` | P1 |
| DEV-FM-02 | 打开与分享 | FileProvider 授权 URI，调用系统「打开方式」与分享面板 | `FileOpener` | P1 |
| DEV-FM-03 | 存储统计 | 按类型统计占用、可用空间、缓存体积；扫描不阻塞主线程 | `StorageStats` | P1 |
| DEV-FM-04 | 清理工具 | 清理分片残留、缓存、失败任务垃圾；白名单保护已完成文件 | `Cleaner` | P1 |
| DEV-FM-05 | 私密空间容器 | 独立目录 + `.nomedia` + 加密存储（AES-GCM，密钥存 Keystore） | `VaultStore` | P1 |
| DEV-FM-06 | 私密空间验证 | 密码（PBKDF2/Argon2 派生）+ 生物识别（BiometricPrompt），失败锁定策略 | `VaultAuth` | P1 |
| DEV-FM-07 | 私密文件迁移 | 移入加密（分块加解密，大文件流式）、移出解密，断电可恢复 | `VaultMigrator` | P1 |
| DEV-FM-08 | 解压 | ZIP/7Z/RAR 与分卷合并，加密包密码输入，路径穿越（Zip Slip）防护 | `ArchiveExtractor` | P2 |
| DEV-FM-09 | 哈希与去重 | MD5/SHA-1/SHA-256 流式计算；按大小+哈希识别重复；清理二次确认 | `HashUtil` `Deduper` | P2 |
| DEV-FM-10 | 私密空间防泄露 | 排除媒体扫描、不在最近任务预览中暴露（FLAG_SECURE 可选）、截图策略可配 | `VaultPrivacy` | P1 |

### 3.10 core-task 任务中心与媒体库（13 项）

| 编号 | 开发功能 | 实现要点 | 关键产物 | 优先级 |
|---|---|---|---|---|
| DEV-TASK-01 | 任务列表 | 分页 + 状态分组（进行中/已完成/失败/已删除），`Paging3` 可选用 | `TaskListScreen` | P0 |
| DEV-TASK-02 | 筛选与搜索 | 类型筛选、关键词搜索（名称/URL），本地 SQL 查询 | `TaskQuery` | P0 |
| DEV-TASK-03 | 任务操作 | 重命名、移动目录、复制链接、删除（仅任务/连带文件）、重下 | `TaskActions` | P0 |
| DEV-TASK-04 | 排序与标签 | 拖拽排序、置顶、标签增删与筛选 | `TaskOrdering` | P1 |
| DEV-TASK-05 | 通知管理 | 前台通知 + 完成/失败通知，按钮动作走 `PendingIntent`（含 `FLAG_IMMUTABLE`） | `DownloadNotifier` | P0 |
| DEV-TASK-06 | 剪贴板识别 | 前台时监听剪贴板（Android 10+ 仅前台可读），正则识别直链/磁力，弹添加条 | `ClipboardWatcher` | P1 |
| DEV-TASK-07 | 系统分享接入 | `ACTION_SEND` / `ACTION_VIEW` 接收，解析文本与文件；`text/plain` 与 `application/x-bittorrent` | `ShareReceiver` | P1 |
| DEV-TASK-08 | 默认下载接管 | 声明能处理 http/https 的 VIEW Intent，设置页引导用户设为默认 | `LinkHandler` | P2 |
| DEV-TASK-09 | 媒体库 | 归集视频/音频/图片，封面提取、排序、播放与定位 | `MediaLibrary` | P1 |
| DEV-TASK-10 | 桌面 Widget | Glance 实现，展示速度与进度，提供暂停全部/新建任务 | `DownloadWidget` | P2 |
| DEV-TASK-11 | 速度曲线与统计 | 环形缓冲采样，曲线绘制（Compose Canvas），今日/累计流量统计 | `SpeedChart` `UsageStats` | P2 |
| DEV-TASK-12 | 备份与恢复 | 任务与链接导出 JSON，恢复未完成任务与分片记录 | `TaskBackup` | P2 |
| DEV-TASK-13 | 反馈与诊断 | 生成脱敏诊断包（设备信息、最近日志、任务状态），用户确认后提交 | `Diagnostics` | P2 |

### 3.11 core-settings 设置（7 项）

| 编号 | 开发功能 | 实现要点 | 关键产物 | 优先级 |
|---|---|---|---|---|
| DEV-SET-01 | 设置框架 | DataStore + `SettingsRepository`，键集中定义，默认值集中管理 | `SettingsRepo` | P0 |
| DEV-SET-02 | 下载与网络设置 | 目录、并发数、线程数、限速、仅 Wi-Fi、移动网络警告 | `DownloadSettings` | P0 |
| DEV-SET-03 | BT 设置 | 顺序下载默认值、做种上限、上传限速、DHT/PEX/LPD 开关、端口 | `BtSettings` | P1 |
| DEV-SET-04 | 浏览器设置 | 搜索引擎、无痕、UA、追踪拦截、清缓存入口 | `BrowserSettings` | P1 |
| DEV-SET-05 | 通知与后台 | 通知开关、保活策略、低电量暂停、电池优化引导 | `BackgroundSettings` | P1 |
| DEV-SET-06 | 外观与语言 | 主题（浅/深/跟随）、动态取色、字号缩放、语言切换 | `AppearanceSettings` | P1 |
| DEV-SET-07 | 隐私与数据 | 一键清除（缓存/Cookie/历史/日志）、隐私政策入口、授权撤销 | `PrivacySettings` | P0 |

### 3.12 feature 层页面（11 项）

| 编号 | 开发功能 | 实现要点 | 关键产物 | 优先级 |
|---|---|---|---|---|
| DEV-UI-01 | 首页/任务中心 | 顶部添加框 + 任务分组列表 + 状态卡；空态引导 | `HomeScreen` | P0 |
| DEV-UI-02 | 新建任务弹层 | 链接粘贴、解析预览、目录/线程/请求头设置、立即开始 | `AddTaskSheet` | P0 |
| DEV-UI-03 | 任务详情页 | 分片/节点视图、速率曲线、文件勾选、做种控制、操作栏 | `TaskDetailScreen` | P0 |
| DEV-UI-04 | 浏览器页 | 标签栏 + 地址栏 + 内容 + 嗅探浮层 | `BrowserScreen` | P0 |
| DEV-UI-05 | 媒体选择面板 | 清晰度/格式/大小/轨道选择 | `MediaPickerSheet` | P0 |
| DEV-UI-06 | 搜索页 | 输入、源选择、分组结果、筛选排序 | `SearchScreen` | P1 |
| DEV-UI-07 | 以图搜源页 | 选图/截图、上传确认、结果列表、置信度标注 | `ImageSearchScreen` | P1 |
| DEV-UI-08 | 播放器页 | 全屏播放、可播区间进度条、下载状态条 | `PlayerScreen` | P0 |
| DEV-UI-09 | 媒体库页 | 网格/列表、分类 Tab、批量操作 | `LibraryScreen` | P1 |
| DEV-UI-10 | 文件页与私密空间 | 文件浏览、私密入口、验证、加密列表 | `FilesScreen` `VaultScreen` | P1 |
| DEV-UI-11 | 设置页 | 分组设置、搜索设置项、重置入口 | `SettingsScreen` | P1 |

### 3.13 平台能力与合规（8 项）

| 编号 | 开发功能 | 实现要点 | 关键产物 | 优先级 |
|---|---|---|---|---|
| DEV-SYS-01 | 前台服务与保活 | Foreground Service 类型声明、通知渠道、厂商后台白名单引导 | `ForegroundTasks` | P0 |
| DEV-SYS-02 | 权限最小化 | 按需申请：通知、存储（SAF/MediaStore）、电池优化白名单；不申请定位/通讯录 | `PermissionFlow` | P0 |
| DEV-SYS-03 | 首次合规提示 | 首启版权声明 + 使用须知 + 隐私政策同意 | `Onboarding` | P0 |
| DEV-SYS-04 | 侵权举报入口 | 设置内举报表单（本地拼装后提交或跳官方邮箱） | `ReportEntry` | P1 |
| DEV-SYS-05 | 崩溃与质量采集 | 本地捕获 + 用户授权上报；不上送标识符 | `CrashGuard` | P1 |
| DEV-SYS-06 | 多语言与 RTL | `values-*` 资源、Compose 字符串资源、伪本地化测试 | `i18n` | P1 |
| DEV-SYS-07 | 大屏适配 | WindowSizeClass 三档布局、折叠屏姿态、平板双栏 | `AdaptiveLayout` | P1 |
| DEV-SYS-08 | 无障碍 | 语义标签、对比度、TalkBack 走查、动态字号 | `a11y` | P1 |

**开发功能清单总量：**144 项（core 能力层 125 项 + feature 页面层 11 项 + 平台与合规 8 项），覆盖需求文档 81 条 FR 的全部落地点。

| 模块 | 条目数 | 模块 | 条目数 |
|---|---|---|---|
| core-common | 10 | core-search | 8 |
| core-network | 8 | core-player | 11 |
| core-download | 16 | core-file | 10 |
| core-bt | 14 | core-task | 13 |
| core-sniffer | 16 | core-settings | 7 |
| core-media | 12 | feature 页面 | 11 |
| 平台与合规 | 8 | **合计** | **144** |

---

## 4. 关键技术方案

### 4.1 多线程分片与断点续传

1. 先用 `HEAD` 探测；若 405/不支持，改用 `GET Range: bytes=0-0` 取 `Content-Range` 推导总长度。
2. 分片规则：`chunkSize = max(1MB, totalSize / (threads * 4))`，最小分片 512KB，避免小文件切太碎。
3. 每个分片独立 `RandomAccessFile` 写入指定偏移；写完后更新 `chunks.json` 中该分片的 `doneBytes`。
4. **落盘策略**：进度记录每 1s 或每 512KB 更新一次，写入 `chunks.json.tmp` 后 `rename` 原子替换，避免写坏。
5. **恢复校验**：恢复时以 `data.part` 实际长度与 `chunks.json` 对账，取较小值作为可信进度，防止断电造成的偏移漂移。
6. **合并策略**：所有分片完成后直接 `rename` 为最终文件名（同一分区原子操作）；跨分区时复制并校验长度后删除源文件。
7. **降级**：若某分片连续 3 次返回 200（服务器忽略 Range），整个任务切单流，其余分片标记取消。

### 4.2 BT 引擎

- 通过 JNI 封装 libtorrent，Java 侧只暴露 `addTorrent` / `selectFiles` / `pause` / `resume` / `stats` / `addTracker` 等必要方法。
- 顺序下载：开启 `sequential_download` 标志 + 文件优先级，首尾分片优先。
- 与播放器协同：BT 引擎每 500ms 上报「已就绪分片位图」，`PlayableRange` 计算连续区间给 ExoPlayer。
- **许可证红线**：libtorrent 本体为 BSD 类许可，但部分封装库/扩展为 GPL。选型阶段必须确认所选发行物许可，若为 GPL/AGPL 且要求闭源发布，必须更换实现或整体开源——这是立项第一决策项。

### 4.3 嗅探

- 顶层用 `WebViewClient.shouldInterceptRequest` 观察请求，不修改响应（避免破坏页面）。
- 注入脚本 hook：
  - `XMLHttpRequest.prototype.open` → 记录 URL；
  - `fetch` → 记录 URL 与响应类型；
  - `URL.createObjectURL` → 标记 blob 源；
  - `MediaSource.addSourceBuffer` → 记录 MIME 与 codec。
- 命中判定：MIME 前缀 `video/`、`audio/`、`application/vnd.apple.mpegurl`、`application/dash+xml`，或扩展名 `.mp4/.m3u8/.mpd/.ts/.m4s/.webm/.mp3/.m4a`。
- 同一播放源按 `(host, path 前缀)` 聚合，避免把 200 个 ts 分片全列出来；列表只展示「媒体条目 + 多清晰度」。
- blob 场景：无直链可用时进入录制兜底，明确提示「将边播边录，质量取决于播放缓存」。

### 4.4 边下边播

- 起本地回环 HTTP 服务（只绑 `127.0.0.1`，随机端口 + 一次性 token 校验），ExoPlayer 通过 `http://127.0.0.1:port/{taskId}?t=token` 播放。
- 服务端实现：
  - 命中已下载区间 → 直接读 `.part` 返回 206；
  - 命中未下载区间 → 触发优先下载该区间（提升对应分片优先级），并挂起请求等待数据（超时 10s 返回 503 供播放器重试）；
  - 支持 `HEAD` 返回总长度与 `Accept-Ranges: bytes`。
- 进度条可拖动范围由 `PlayableRange` 提供，UI 层禁用越界拖动。

### 4.5 私密空间

- 目录：`files/vault/`，内部文件名与真实文件名解耦（映射表加密存储）。
- 加密：AES-256-GCM，分块（4MB）加密，随机 IV 存块头；密钥由 Keystore 中的主密钥包裹，主密钥不可导出。
- 验证：密码经 Argon2id/PBKDF2 派生校验值；生物识别走 `BiometricPrompt`，成功后由 Keystore 解锁主密钥。
- 防泄露：目录放 `.nomedia`；`MediaScannerConnection` 不扫描；应用切后台时可选 `FLAG_SECURE`；最近任务缩略图脱敏。
- 迁移中断恢复：迁移前写 `migration.json` 记录进度，中断后按记录续做，避免半加密文件。

### 4.6 后台保活与功耗

- 使用 Foreground Service（`dataSync` 类型）+ 常驻通知；Android 15 对 `dataSync` 有时长限制，需在到达限制前保存断点并停止，下次前台恢复。
- 不采用黑科技保活（互相拉起、1 像素 Activity、双进程守护），避免商店审核风险与耗电投诉。
- 低电量模式（`PowerManager.isPowerSaveMode`）下按设置暂停非必要任务；做种在充电 + Wi-Fi 条件下才启用。

### 4.7 限速实现

令牌桶：`BandwidthLimiter` 持有全局桶（字节/秒）与每任务子桶；每次读 socket 前申请令牌，不足时挂起 `delay`。限速精度容忍 ±15%。

---

## 5. 数据模型（Room）

| 表 | 关键字段 | 说明 |
|---|---|---|
| `task` | id(PK)、type(HTTP/BT/M3U8/DASH/NETDISK/SHORTVIDEO)、url、name、dir、size、doneBytes、status、priority、createdAt、updatedAt、errorCode、speedLimit、threads、headersJson、checksum | 任务主表 |
| `task_chunk` | taskId(FK)、index、start、end、done、retry | 分片明细（HTTP 任务） |
| `bt_file` | taskId(FK)、path、size、selected、priority、doneBytes | BT 文件选择 |
| `bt_peer` | taskId(FK)、addr、client、down、up、source | 节点快照（可定期清理） |
| `media_item` | id、taskId、kind(VIDEO/AUDIO/IMAGE/DOC)、title、path、duration、resolution、coverPath、addedAt | 媒体库 |
| `play_history` | mediaId(PK)、positionMs、updatedAt | 续播 |
| `search_source` | id、name、type、configJson、enabled、order | 检索源 |
| `search_history` | id、keyword、createdAt | 搜索历史 |
| `domain_rule` | host、action(AUTO/MANUAL/SKIP)、createdAt | 接管规则 |
| `rss_feed` | id、url、enabled、rulesJson、lastCheckAt | RSS 订阅 |
| `vault_entry` | id、encName、origName、size、addedAt | 私密空间映射 |
| `usage_stat` | date(PK)、downBytes、upBytes | 流量统计 |

**迁移规范：**每次表结构变更必须提供 `Migration`，禁止 `fallbackToDestructiveMigration()`；迁移需有单测（建旧库 → 迁移 → 断言）。

---

## 6. 工程规范

### 6.1 目录与命名

```
flowget/
├── app/                     # 壳工程
├── core/
│   ├── common/  network/  download/  bt/  sniffer/
│   ├── media/  player/  file/  search/  security/  ui/  test/
├── feature/
│   ├── task/  browser/  search/  player/  files/  settings/
├── build-logic/             # Convention Plugins
├── gradle/libs.versions.toml
├── docs/
│   ├── prd/
│   ├── tech/
│   └── site-adapters/       # 站点适配清单与回归用例
└── .github/workflows/
```

- 包名：`com.flowget.app`（壳）、`com.flowget.core.download` 等按模块后缀。
- 类命名：`XxxScreen`（Compose 屏）、`XxxViewModel`、`XxxUseCase`、`XxxRepository`、`XxxDataSource`、`XxxEngine`、`XxxManager`（仅限范围有限的协调器）。
- 资源命名：`ic_`（图标）、`bg_`、`color_`、`dimen_`、`string_`，模块内加前缀避免合并冲突。
- 禁止：`Manager`/`Util` 泛滥（工具类必须带业务语义，如 `BandwidthLimiter` 而非 `NetUtil`）。

### 6.2 代码规范

- 遵循 Kotlin 官方 Coding Conventions + Android 官方架构指南；缩进 4 空格，行宽 120。
- 强制静态检查：
  - `ktlint`（格式）
  - `detekt`（复杂度、魔法数、长函数、异常吞噬）
  - Android Lint（`abortOnError = true`，`NewApi`/`MissingPermission` 必须清零）
- 复杂度门限：单函数 ≤ 40 行、圈复杂度 ≤ 10、单文件 ≤ 500 行；超出需拆分或注释说明。
- 禁止在代码中硬编码中文文案（走 `strings.xml`）；禁止硬编码 URL、密钥、包名。
- 协程规范：禁止 `GlobalScope`；IO 必须 `Dispatchers.IO`；`suspend` 函数必须支持取消；`Flow` 使用 `flowOn` 指定上游调度器。
- 异常处理：不得空 catch；顶层任务必须捕获 `Throwable` 并转 `ErrorCode`，绝不让下载协程崩溃整个进程。
- 空安全：对外 API 不使用 `!!`；平台类型必须显式判空。
- 不可变优先：`data class` + `val`，UI State 全部不可变。

### 6.3 Git 规范

**分支模型（简化 Git Flow）**

| 分支 | 用途 | 规则 |
|---|---|---|
| `main` | 可发布分支 | 每次合并即产出一个可上架构建；受保护，禁止直接推送 |
| `develop` | 集成分支 | 日常合并目标 |
| `feature/<模块>-<简述>` | 功能开发 | 从 `develop` 切出，合回 `develop` |
| `fix/<简述>` | 缺陷修复 | 从 `develop` 切出 |
| `release/<x.y.z>` | 发布准备 | 只允许版本号、文案、配置类改动 |
| `hotfix/<x.y.z>` | 线上紧急修复 | 从 `main` 切出，合并回 `main` 与 `develop` |

**提交信息（Conventional Commits）**

```
<type>(<scope>): <subject>

type: feat | fix | perf | refactor | test | docs | build | ci | chore | revert
scope: download | bt | sniffer | media | player | file | search | task | settings | core | ci
```

示例：`feat(download): 支持分片进度原子落盘与恢复对账`
要求：subject 不超过 50 字，用中文描述「做了什么」，不写「修改了一些代码」。

**PR 规则**

1. 单个 PR 只做一件事，改动行数建议 ≤ 400 行（不含生成代码与资源）。
2. 至少 1 名 reviewer 通过；CI 全绿（lint + 单测 + 构建）方可合并。
3. 合并方式统一 **Squash Merge**，保留清晰的单条提交语义。
4. PR 描述必须包含：变更点、影响范围、验证方式（手动步骤/截图/录屏）、风险与回滚方案。
5. 涉及数据库迁移、权限、前台服务、`AndroidManifest` 的改动，必须标注 `[BREAKING-CHECK]` 并指定第二 reviewer。

### 6.4 版本号与发布

- 遵循 **SemVer 2.0.0**：`MAJOR.MINOR.PATCH`。
  - MAJOR：不兼容的数据结构/包名/权限变更；
  - MINOR：新增功能；
  - PATCH：修 bug。
- `versionCode` 规则：`MAJOR*10000 + MINOR*100 + PATCH`，每次上架严格递增。
- `CHANGELOG.md` 按 `Keep a Changelog` 维护，发布前由 release 分支补齐。
- 每次发布打 tag：`v1.2.3`，tag 信息内附构建号与变更摘要。

### 6.5 依赖与许可证合规

| 类别 | 允许 | 需评审 | 禁止 |
|---|---|---|---|
| 许可证 | Apache-2.0、MIT、BSD-2/3、ISC | LGPL（须动态链接且可替换）、MPL-2.0 | GPL-2.0/3.0、AGPL、SSPL（闭源发布场景） |

流程：

1. 引入任何新依赖前，提交 `docs/tech/licenses.md` 登记：库名、版本、许可证、用途、是否修改源码。
2. CI 增加许可证扫描（如 `licensee` / `gradle-license-report`），发现 GPL/AGPL 直接失败。
3. FFmpeg 若使用 LGPL 构建：必须动态加载 `.so`、不静态链接、提供许可证文本与源码获取方式说明。
4. 所有第三方声明集中到应用内「开源许可」页面（AboutLibraries 生成）。

### 6.6 日志与错误码规范

- 日志分级：`V`（仅开发）、`D`（调试路径）、`I`（关键状态变更）、`W`（可恢复异常）、`E`（任务失败/崩溃）。
- 格式：`[模块][taskId] 消息 key=value`，禁止拼接大段 JSON。
- **脱敏红线**：URL 的 `token`/`sign`/`cookie`/`Authorization` 必须经 `Redactor` 处理；不得打印完整 Cookie、手机号、本机路径中的用户名。
- Release 包默认只保留 `W/E`，日志文件滚动上限 5MB × 3 份，用户可一键清除。
- 错误码：`模块前缀 + 4 位数字`，例如 `ENG-1003` 表示「服务器不支持分段且回退失败」。错误码表与文案分离，文案可多语言。

### 6.7 测试规范

| 层级 | 范围 | 工具 | 门限 |
|---|---|---|---|
| 单元测试 | `core-*` 纯逻辑、状态机、解析器 | JUnit5 + MockK + Turbine | `core-download`/`core-bt`/`core-media` 行覆盖率 ≥ 70%，其余 ≥ 50% |
| 集成测试 | Room 迁移、文件读写、代理服务 | Robolectric / 仪器测试 | 关键路径全覆盖 |
| UI 测试 | 任务添加、播放器、私密空间 | Compose UI Test | P0 页面主流程全覆盖 |
| 性能测试 | 冷启动、内存、下载吞吐 | Macrobenchmark + Profiler | 见第 8 章基线 |
| 稳定性 | 长时下载、弱网、杀进程 | Monkey + 自定义弱网脚本 | 8 小时无崩溃、无任务丢失 |

必测场景（与需求验收对齐）：断点续传（断网/杀进程/重启）、Range 不支持降级、m3u8 合并、DASH 合轨、BT 顺序预览、边下边播越界拖动、私密空间越权访问、SD 卡写入失败。

### 6.8 安全规范（对齐 OWASP MASVS）

- **存储**：Cookie、登录态、私密空间密钥一律 Keystore 保护；禁止明文写入 SharedPreferences/日志/备份。
- **传输**：默认禁明文；`android:usesCleartextTraffic=false`，按域名白名单例外；不做全局证书信任放宽。
- **组件暴露**：`exported` 默认 false；必须导出的 Activity/Receiver 校验 Intent 来源与参数；`PendingIntent` 必须带 `FLAG_IMMUTABLE`。
- **WebView**：禁 `setAllowFileAccessFromFileURLs` / `setAllowUniversalAccessFromFileURLs`；JS 桥只暴露白名单方法，参数强校验；不加载不可信 `file://`。
- **路径安全**：解压与文件操作必须校验规范化路径在目标目录内（防 Zip Slip / 目录穿越）。
- **注入**：所有外部输入（链接、文件名、RSS 内容）做长度与字符校验，SQL 全参数化。
- **备份**：`android:allowBackup=false` 或自定义备份规则排除敏感目录。
- **依赖**：CI 每周跑依赖漏洞扫描（`dependency-check` / GitHub Dependabot）。

### 6.9 隐私合规

- 隐私政策必须逐项列明：收集的数据类型、用途、存储位置、保留期、撤回方式。
- 「无广告无追踪」是对外承诺，必须在 CI 中扫描依赖树，出现 `analytics`/`ads`/`tracking` 类库直接失败。
- 设备标识：不采集 IMEI/IMSI/MAC/AndroidID 用于追踪；如上报崩溃，使用随机安装 ID 且可重置。
- 权限申请必须「功能触发时」申请并解释用途，不做启动即申请。
- 上架前准备：隐私政策 URL、权限说明表、BT/P2P 功能说明、内容合规声明、举报渠道。

### 6.10 CI/CD 与发布

```
PR:      lint + detekt + unit test + assembleDebug + license scan
develop: 同上 + 仪器测试（模拟器矩阵 API 26/30/34）
release: 签名 assembleRelease(AAB) + 混淆校验 + 体积检查 + 上传内测轨道
tag:     发布到正式轨道（分阶段放量 5% → 20% → 50% → 100%）
```

- 签名密钥存 CI Secret，禁止入库；`keystore` 与密码分离保管，指定两人备份。
- 混淆（R8）必须保留 JNI 与反射相关类（libtorrent 封装、Room、序列化模型），维护 `proguard-rules.pro` 并做混淆后冒烟测试。
- 崩溃率红线：正式轨道崩溃率 > 1% 立即停止放量并回滚；提供「回滚到上一版本」的快速通道。

### 6.11 代码评审清单（Reviewer 必查）

1. 状态机是否有非法跃迁？并发是否有共享可变状态未加锁？
2. 文件写入是否原子？异常/取消时是否留下半成品或泄漏句柄？
3. 协程是否可取消？是否在 `GlobalScope` 或主线程做 IO？
4. 新增权限/导出组件/前台服务类型是否必要且已在文档说明？
5. 日志是否泄漏 URL token、Cookie、本地路径？
6. 新增依赖的许可证是否登记？是否引入 GPL？
7. 是否有对应单测？表结构变更是否带迁移与迁移测试？
8. UI 是否适配深色模式、大字号、平板与 RTL？

### 6.12 文档规范

- 需求变更：先改需求文档并递增版本，再改代码；PR 描述中引用 FR 编号。
- 技术方案：涉及新模块、新协议、新依赖时，需在 `docs/tech/` 提交设计说明（问题、方案对比、结论、风险）。
- 站点适配：`docs/site-adapters/` 每个适配器一份说明（域名、解析规则、失效判定、回归样例、最近验证日期）。
- 事故复盘：线上问题 24 小时内产出复盘（时间线、根因、影响、改进项与责任人）。

---

## 7. 关键接口约定

### 7.1 模块间接口（示例）

```kotlin
interface DownloadEngine {
    suspend fun enqueue(req: DownloadRequest): TaskId
    fun observe(taskId: TaskId): Flow<TaskSnapshot>
    fun observeAll(): Flow<List<TaskSnapshot>>
    suspend fun pause(taskId: TaskId)
    suspend fun resume(taskId: TaskId)
    suspend fun cancel(taskId: TaskId, deleteFiles: Boolean)
    suspend fun setSpeedLimit(taskId: TaskId?, bytesPerSec: Long?)
}

interface MediaResolver {                 // 嗅探结果 → 可下载计划
    suspend fun resolve(url: String, headers: Map<String, String>): ResolvedMedia
}

interface SearchSource {                  // 检索源插件
    val id: String
    val type: SourceType
    suspend fun search(keyword: String, page: Int): List<SearchItem>
}

interface PlaybackSource {                // 边下边播数据源
    fun playableRanges(taskId: TaskId): Flow<List<LongRange>>
    fun localUrl(taskId: TaskId): String
}
```

约定：所有跨模块接口返回 `Flow`/`suspend`，不返回回调；接口参数使用不可变数据类；接口变更需同步更新本文档。

### 7.2 内部数据交换

- 任务快照 `TaskSnapshot`：不可变，含 `progress/doneBytes/speed/status/errorCode`，UI 直接渲染。
- 引擎 → UI 推送频率：进度 4Hz，通知 1Hz，统计 1Hz；避免高频刷新导致掉帧。

---

## 8. 质量基线

| 指标 | 基线 | 测量方式 |
|---|---|---|
| 冷启动（中端机） | ≤ 1.2s 首帧 | Macrobenchmark |
| 常驻内存（10 任务下载中） | ≤ 180MB | Profiler |
| 空闲内存 | ≤ 90MB | Profiler |
| 单任务下载线程上限 | 16 | 配置约束 |
| 分片进度落盘频率 | ≤ 1 次/秒/任务 | 代码评审 + 压测 |
| 崩溃率 | < 0.5% | 自建采集 |
| ANR 率 | < 0.3% | 自建采集 |
| 安装包体积（AAB 下载量） | 目标 ≤ 35MB（含 BT 与解码库） | CI 体积检查 |
| 续传成功率 | ≥ 99% | 弱网脚本回归 |
| 嗅探成功率（适配清单站点） | ≥ 90% | 站点回归集 |

> 体积风险提示：BT 引擎与 FFmpeg 会显著增大包体，必须启用 ABI 分包（`abiFilters` + App Bundle）、按需下载或裁剪 FFmpeg 组件。

---

## 9. 交付物清单

| 类别 | 交付物 | 位置 |
|---|---|---|
| 需求 | 产品需求文档 | `docs/prd/` |
| 技术 | 本文档（技术设计与工程规范） | `docs/tech/` |
| 技术 | 站点适配清单与回归用例 | `docs/site-adapters/` |
| 技术 | 开源许可证登记表 | `docs/tech/licenses.md` |
| 工程 | 可编译工程 + Convention Plugins + CI 流水线 | 仓库根目录 |
| 工程 | 数据库 Schema 与迁移脚本 | `core/*/schemas/` |
| 测试 | 单测/仪器测试/弱网脚本/性能基线报告 | 仓库 `test/` 与 CI 产物 |
| 合规 | 隐私政策、用户协议、权限说明表、BT 功能说明 | `docs/legal/` |
| 发布 | 签名 AAB、CHANGELOG、版本说明 | CI 产物 |

---

## 10. 主要技术风险与对策

| 风险 | 影响 | 对策 |
|---|---|---|
| BT 库许可证不满足闭源要求 | 无法按计划发布 | 立项首周完成许可证核实，备选方案为整体开源或更换实现 |
| 安卓后台限制收紧（dataSync 时长） | 长任务被中断 | 断点频繁落盘 + 恢复引导 + 前台恢复续传；按系统版本分流策略 |
| WebView 内核差异 | 嗅探在部分机型失效 | 拦截层不依赖具体内核特性；关键页面提供录制兜底 |
| 短视频/网盘适配频繁失效 | 功能可用性波动 | 适配器插件化 + 版本化配置 + 失效监控；明确降级路径 |
| FFmpeg 合轨性能与体积 | 低端机卡顿/包体膨胀 | 优先 `-c copy` 重封装、限制并发、ABI 分包 |
| 大文件分片合并耗时 | 用户感知「下完了还在处理」 | 合并阶段独立进度提示；同分区 rename 免拷贝 |
| 私密空间数据损坏 | 用户文件不可恢复 | 分块加密 + 迁移日志 + 断电恢复校验；密钥备份提示 |

> （注：部分内容由豆包 AI 生成）