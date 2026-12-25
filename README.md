# 汇流 Flowget

> 找得到、下得快、断得续、看得成

汇流（Flowget）是面向 Android 8.0+ 的纯本地全能下载器：统一管理 HTTP/HTTPS/FTP 直链、BT/磁力、HLS/DASH 网页流媒体、网盘公开分享与短视频/AIGC 产物，支持多线程分段与断点续传、内置浏览器嗅探、清晰度选择与分片合并、边下边播、私密空间、文件管理与压缩包解压/校验/去重。

- 应用包名：`com.flowget.app`
- 版本：统一由根目录 `version.properties` 管理（`VERSION_NAME` / `VERSION_CODE`），构建与界面展示自动读取，不在其他位置硬编码
- 语言：Kotlin + Jetpack Compose Material3，Room + DataStore，Media3 ExoPlayer，OkHttp，libtorrent4j（MIT/BSD）
- 不含任何广告 SDK、行为追踪 SDK、社交登录 SDK
- 界面：自研「汇流 · 流光」主题——深海蓝 / 流光青渐变、柔光渐变背景、玻璃质感卡片与悬浮 Dock 导航，支持浅色/深色自适应、任务中心/设置页一键主题切换、全局内容色适配与异形屏安全区

## 文档
- 产品需求文档：`docs/汇流Flowget-产品需求文档.md`
- 开发文档：`docs/汇流Flowget-开发文档.md`
- 功能实现与复核报告：`docs/tech/verification-report.md`
- 架构说明：`docs/tech/architecture.md`
- 许可证登记：`docs/tech/licenses.md`
- 合规文档：`docs/legal/`
- 站点适配清单：`docs/site-adapters/`
- 版本文件：`version.properties`

## 功能总览
- **下载引擎**：粘贴/分享/批量导入直链，多线程 Range 分段（1–16 线程，默认 8），服务端不支持 Range 自动回退单线程；分片进度 `chunks.json` 原子落盘 + Room 持久化，杀进程/断网/重启续传；队列并发、置顶、暂停/继续/删除/重下；失败自动重试、指数退避；全局/单任务/Wi-Fi/移动网络限速；完整性校验（大小/MD5/SHA-1/SHA-256）；Cookie/Referer/自定义请求头；同名自动序号；错误分类；定时下载与带宽计划；FTP 被动模式下载与续传。
- **BT / 磁力**：.torrent bencode 解析与 magnet 解析预览，文件勾选与优先级、DHT/PEX/LPD、顺序下载、做种开关/分享率/时长/上传限速、Tracker 管理、Peer 详情、种子导出、RSS 自动下载、代理支持（基于 libtorrent4j + libtorrent 原生库）。
- **浏览器与嗅探**：玻璃悬浮地址栏、Hero 主页与嗅探/资源/书签快捷入口、带文字标签的悬浮底栏；多标签/无痕、地址栏搜索、书签导航、页面内查找、历史记录、域名接管规则；请求拦截 + JS hook 嗅探 MP4/WebM/HLS/DASH/音频；清晰度、音轨、字幕选择；AES-128 合法解密、TS 合并、DASH 音视频无重编码合轨、字幕同目录保存、纯音频导出 m4a；blob 屏幕录制兜底；页面资源批量下载与整页图片原图/去重；短视频平台解析（公开内容 + 适配清单与降级；抖音等分享文案自动识别并解析 `play_addr` 直链，避免下载分享页 HTML，抖音同时提供平台水印版与无水印版候选）；AIGC 原画质产物提取；登录态 Cookie 继承；直播 m3u8 录制。
- **API 管理**：设置 → 工具 → API 管理，统一增删改视频解析/网盘解析/字幕搜索/以图搜源/在线源目录/搜索引擎/BT 索引 API；内置视频/网盘页面解析明确展示为 `{url}` 页面接口模板并支持编辑/代理改造；支持 GET/POST、Headers、Body 模板、域名/平台绑定、启停、单条重置与恢复默认，接口失效直接界面替换无需改代码；自定义搜索源仍在「搜索 → 源管理」管理。
- **搜索与搜源**：折叠式筛选面板与条件摘要；默认开启深度搜索（并发抓取前两页、扩展磁力/网盘查询、扫描更多结果页）；搜索结果内 BT 链接逐条检测/批量检测（有效/无效/暂时无法确认）；搜索源可用性检测；搜索源发现（关键词搜索内置候选/JSON/HTML/Torznab/RSS/视频与网盘解析 API 模板、在线目录拉取检测、联网发现网页候选，检测通过后添加到用户搜索源或 API 管理）；内置搜索源清单展示接口地址，用户添加源统一标注管理；内置多通道并行检索（无需配置，可在「搜索 → 源管理」逐项启停）——网页搜索（主引擎 + 360 / Bing RSS 备用）、网盘分享检索（定向提取百度/夸克/阿里/蓝奏等链接与提取码）、9 个内置 BT 通道（BTDig、BT4G、Torrent Kitty、Sukebei Nyaa、Nyaa、JavDB 番号磁力、apibay、Torrents-CSV、网页磁力扫描；兼容 `GVG-545` / `GVG.545` / `GVG 545` 等分隔符写法，中文关键词自动解析英文别名）；另支持用户自配 JSON API / HTML / Torznab 搜索源，并发超时、部分失败容错、去重排序、按来源分组、筛选排序本地实时生效；以图搜源（dHash 本地特征比对 + 可选远程接口）、视频片段关键帧溯源、结果关联下载、隐私授权与缓存清理。
- **网盘解析**：识别百度/夸克/阿里云盘/115/天翼/蓝奏公开分享链接；官方 WebView 授权登录，Cookie 经 Keystore AES-GCM 加密存储；官方可获取直链时复用多线程引擎接管，受限时回退官方流程，不破解提取码/登录/加密/限速。
- **播放**：ExoPlayer + 本地回环代理（127.0.0.1 + token + Range 206 + 未下载区间等待 + MP4 虚拟快速启动）实现直链/BT/HLS 边下边播；合集播放列表（BT 多文件/目录/压缩包按需解压全部集数、选集、上一集/下一集、自动连播、每集独立续播）；自绘进度条显示已播放/已缓冲/边下边播可播边界与拖动时间气泡，支持精确定位与超界回弹，可播时长按已下载字节比例换算并限制拖动；悬浮玻璃控制层 3.6 秒自动隐藏，横屏紧凑单行控制；播放设置采用分组底部面板（播放/画面/字幕/更多）并支持横竖屏安全区；底部一键全屏播放（隐藏系统栏并切横屏）；手势亮度/音量/进度、倍速、缩放/镜像/旋转/比例、横竖屏、PiP 小窗；下载状态联动；DLNA 投屏；后台音频 MediaSessionService；外挂/在线字幕、样式调节、睡眠定时。
- **文件与私密空间**：文件浏览、存储统计、清理、打开/分享；应用私有目录文件/文件夹导出到公共 Downloads/Flowget 或通过 SAF 选择外部目录（含递归导出、同名序号、进度提示）；ZIP/7Z/RAR/分卷/加密解压（Zip Slip 防护）；MD5/SHA 校验与重复文件检测；私密空间 AES-256-GCM 分块加密 + Android Keystore + PBKDF2 密码 + 生物识别 + `.nomedia` + FLAG_SECURE + 断电可恢复迁移；私密空间列表支持视频/图片加密缩略图（首次临时解密生成后删除明文，缩略图加密缓存，锁定清空内存）；媒体库/文件管理移入时直接内联解锁或首次设密并继续移入，系统文件选择器打开期间暂停自动锁定避免返回后移入失败。
- **任务与媒体库**：视频/图片真实封面缩略图（视频首帧+时长角标、图片采样+方向校正、内存/磁盘缓存，媒体库/文件列表/任务卡片统一显示）；统一任务中心状态/类型/搜索；重命名/移动目录/复制链接/删除任务或连带文件/重下；媒体库自动归集视频/音频/图片/文档（含多文件 BT 种子）；通知栏进度/完成/失败与快捷操作；剪贴板前台识别；系统分享与外链接管；任务备份导入导出；桌面 Widget；速度曲线与流量统计；脱敏诊断与反馈/侵权举报；首启版权与隐私同意引导。

## 构建与打包
环境要求：JDK 17、Android SDK（compileSdk 35、build-tools 35）、Android 8.0+ 设备（API 26+）。

Release 签名：keystore 不入库，通过环境变量或本地 `local.properties`（已被 `.gitignore` 忽略）提供：
`ANDROID_KEYSTORE_PASSWORD` / `ANDROID_KEY_ALIAS` / `ANDROID_KEY_PASSWORD`（或 `FLOWGET_STORE_PASSWORD` / `FLOWGET_KEY_ALIAS` / `FLOWGET_KEY_PASSWORD`）。签名文件放在 `app/flowget-release.jks`；未配置时 Release 构建自动回退 debug 签名。

```bash
# 单元测试
./gradlew :app:testDebugUnitTest

# Debug APK
./gradlew :app:assembleDebug

# Release APK
./gradlew :app:assembleRelease
```

产物：
- `app/build/outputs/apk/debug/app-debug.apk`
- `app/build/outputs/apk/release/app-release.apk`
- `dist/Flowget-v<version>.apk` 与 `dist/Flowget-v<version>-package.zip`（以 `version.properties` 的版本号命名）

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
version.properties           # 全项目唯一版本来源
.github/workflows/build.yml  # GitHub Action 测试、构建与 Release 发布
```

## 软件免责声明
> 软件免责声明
> 本软件为个人兴趣爱好开发产物，仅供个人学习、娱乐、非商业性质免费使用。本人对本软件享有全部合法知识产权，**未经作者本人书面许可，任何单位及个人不得对本软件进行二次开发、修改、复刻、衍生创作，不得将本软件及相关资源用于商业盈利、引流变现、付费售卖等一切牟利行为**，严禁任何违规商用、二次开发及非法传播行为。本软件无任何商业用途及商业服务属性，使用者在使用本软件的过程中，需自觉遵守当地法律法规及网络使用规范。因违规使用、私自篡改软件内容、非法商用、不当操作软件所造成的一切直接或间接损失、法律责任、纠纷风险等，均由使用者本人自行承担，软件作者不承担任何连带法律责任与相关后果。凡下载、安装、使用本软件，即代表本人已完整阅读、理解并自愿接受本声明全部条款。
