# 汇流 Flowget

> 找得到、下得快、断得续、看得成

汇流（Flowget）是面向 Android 8.0+ 的纯本地全能下载器：统一管理 HTTP/HTTPS/FTP 直链、BT/磁力、HLS/DASH 网页流媒体、网盘公开分享与短视频/AIGC 产物，支持多线程分段与断点续传、内置浏览器嗅探、清晰度选择与分片合并、边下边播、私密空间、文件管理与压缩包解压/校验/去重。

- 应用包名：`com.flowget.app`
- 版本：`1.0.0`（versionCode 10000）
- 语言：Kotlin + Jetpack Compose Material3，Room + DataStore，Media3 ExoPlayer，OkHttp，libtorrent4j（MIT/BSD）
- 不含任何广告 SDK、行为追踪 SDK、社交登录 SDK
- 界面：全局 Apple iOS 系统风格（分组卡片设置页、iOS 开关/分段控件/搜索框、悬浮胶囊底部 Tab 栏、浅色/深色自适应）

## 文档
- 产品需求文档：`docs/汇流Flowget-产品需求文档.md`
- 开发文档：`docs/汇流Flowget-开发文档.md`
- 功能实现与检测报告（81 FR + 144 DEV 逐条映射）：`docs/tech/verification-report.md`
- 架构说明：`docs/tech/architecture.md`
- 许可证登记：`docs/tech/licenses.md`
- 合规文档：`docs/legal/`
- 站点适配清单：`docs/site-adapters/`

## 功能总览
- **下载引擎**：粘贴/分享/批量导入直链，多线程 Range 分段（1–16 线程，默认 8），服务端不支持 Range 自动回退单线程；分片进度 `chunks.json` 原子落盘 + Room 持久化，杀进程/断网/重启续传；队列并发、置顶、暂停/继续/删除/重下；失败自动重试、指数退避；全局/单任务/Wi-Fi/移动网络限速；完整性校验（大小/MD5/SHA-1/SHA-256）；Cookie/Referer/自定义请求头；同名自动序号；错误分类；定时下载与带宽计划；FTP 被动模式下载。
- **BT / 磁力**：.torrent bencode 解析与 magnet 解析预览，文件勾选与优先级、DHT/PEX/LPD、顺序下载、做种开关/分享率/时长/上传限速、Tracker 管理、Peer 详情、种子导出、RSS 自动下载、代理支持（基于 libtorrent4j + libtorrent 原生库）。
- **浏览器与嗅探**：多标签/无痕、地址栏搜索、书签导航、页面内查找、历史记录、域名接管规则；请求拦截 + JS hook 嗅探 MP4/WebM/HLS/DASH/音频；清晰度、音轨、字幕选择；AES-128 合法解密、TS 合并、DASH 音视频无重编码合轨、字幕同目录保存、纯音频导出 m4a；blob 屏幕录制兜底；页面资源批量下载与整页图片原图/去重；短视频平台解析（抖音/快手/小红书/B站/视频号公开内容 + 适配清单与降级）；AIGC 原画质产物提取；登录态 Cookie 继承；直播 m3u8 录制。
- **搜索与搜源**：默认启用内置全网网页搜索（无需配置，按规则搜索网页并提取磁力/网盘/直链/媒体链接）+ 用户自配 JSON API / HTML / Torznab 搜索源，并发 8s 超时、部分失败容错、去重排序、按来源分组、云盘标注提取码与限制状态；以图搜源（dHash 本地特征比对 + 可选远程接口）、视频片段关键帧溯源、结果关联下载、隐私授权与缓存清理。
- **网盘解析**：识别百度/夸克/阿里云盘/115/天翼/蓝奏公开分享链接；官方 WebView 授权登录，Cookie 经 Keystore AES-GCM 加密存储；官方可获取直链时复用多线程引擎接管，受限时回退官方流程，不破解提取码/登录/加密/限速。
- **播放**：ExoPlayer + 本地回环代理（127.0.0.1 + token + Range 206 + 未下载区间等待）实现直链/BT/HLS 边下边播；可播区间限制拖动；手势亮度/音量/进度、倍速、缩放/镜像/旋转/比例、横竖屏、PiP 小窗；下载状态联动；播放历史续播；DLNA 投屏；后台音频 MediaSessionService；外挂/在线字幕、样式调节、睡眠定时。
- **文件与私密空间**：文件浏览、存储统计、清理、打开/分享；ZIP/7Z/RAR/分卷/加密解压（Zip Slip 防护）；MD5/SHA 校验与重复文件检测；私密空间 AES-256-GCM 分块加密 + Android Keystore + PBKDF2 密码 + 生物识别 + `.nomedia` + FLAG_SECURE + 断电可恢复迁移。
- **任务与媒体库**：统一任务中心状态/类型/搜索；重命名/移动目录/复制链接/删除任务或连带文件/重下；媒体库自动归集视频/音频/图片/文档；通知栏进度/完成/失败与快捷操作；剪贴板前台识别；系统分享与外链接管；任务备份导入导出；桌面 Widget；速度曲线与流量统计；脱敏诊断与反馈/侵权举报；首启版权与隐私同意引导。

## 构建与打包
环境要求：JDK 17、Android SDK（compileSdk 35、build-tools 35）、Android 8.0+ 设备（API 26+）。

```bash
# 单元测试
./gradlew :app:testDebugUnitTest

# Debug APK
./gradlew :app:assembleDebug

# Release APK（本地签名配置见 app/build.gradle.kts / app/flowget-release.jks）
./gradlew :app:assembleRelease
```

产物：
- `app/build/outputs/apk/debug/app-debug.apk`
- `app/build/outputs/apk/release/app-release.apk`
- `dist/Flowget-v1.0.0.apk`（Release 签名 APK）
- `dist/Flowget-v1.0.0-package.zip`（APK + 文档打包）

## 目录结构
```
app/                         # 应用模块（包结构对齐文档 core-* / data / feature）
  src/main/java/com/flowget/app/
    core/common|network|download|bt|sniffer|media|search|player|file|netdisk|task/
    data/db|settings|repo/
    feature/task|browser|search|player|files|settings|common/
    ui/theme/
  src/main/jniLibs/          # libtorrent4j 原生库（arm64-v8a / armeabi-v7a / x86_64）
  src/test/                  # JVM 单元测试
docs/                        # 需求、开发、合规、许可证、适配清单、验证报告
```
