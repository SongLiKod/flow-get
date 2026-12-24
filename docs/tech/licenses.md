# 第三方组件与许可证登记表

| 组件 | 版本 | 许可证 | 用途 | 是否修改源码 | 闭源兼容 |
|---|---|---|---|---|---|
| Kotlin / kotlinx.coroutines | 2.0.21 / 1.9.0 | Apache-2.0 | 语言与协程 | 否 | 是 |
| Jetpack Compose / Material3 | BOM 2025.10.00 / 1.4.0 | Apache-2.0 | UI | 否 | 是 |
| AndroidX Core / Lifecycle / Navigation / Activity | 按版本目录 | Apache-2.0 | 基础组件 | 否 | 是 |
| Room / DataStore / WorkManager | 2.6.1 / 1.1.7 / 2.10.0 | Apache-2.0 | 数据持久化与调度 | 否 | 是 |
| Media3（ExoPlayer / Session / UI / HLS / DASH / OkHttp） | 1.4.1 | Apache-2.0 | 播放、流媒体与后台音频 | 否 | 是 |
| OkHttp / Okio | 4.12.0 | Apache-2.0 | HTTP 客户端 | 否 | 是 |
| jsoup | 1.18.1 | MIT | 内置网页搜索结果 HTML 解析 | 否 | 是 |
| libtorrent4j | 2.1.0-39 | MIT | BT/磁力 JNI 封装 | 否 | 是 |
| libtorrent（libtorrent4j 内置原生库） | 2.1.x | BSD-3-Clause | BT 协议栈（DHT/PEX/LPD/顺序下载/做种） | 否 | 是 |
| zip4j | 2.11.5 | Apache-2.0 | ZIP 与加密 ZIP 解压 | 否 | 是 |
| junrar | 7.5.5 | BSD / UnRAR 限制 | RAR 解压（仅解压） | 否 | 是（需注意 UnRAR 再分发条款） |
| Apache Commons Compress | 1.27.1 | Apache-2.0 | 7Z 解压 | 否 | 是 |
| XZ for Java | 1.10 | Public Domain / LGPL 例外 | 7Z LZMA2 支持 | 否 | 是 |
| Android Keystore / BiometricPrompt / MediaExtractor / MediaMuxer / MediaRecorder | Android SDK | Android SDK License | 加密、验证、音视频重封装与录制兜底 | 否 | 是 |

> 未引入 FFmpeg 静态库（使用系统 MediaExtractor/MediaMuxer 无重编码封装与纯音频导出），未引入任何广告/追踪 SDK。原生库按 ABI 分包：arm64-v8a、armeabi-v7a、x86_64。
