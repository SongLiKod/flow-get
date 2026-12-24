# 权限说明表

| 权限 | 是否必需 | 说明 | 拒绝后的降级 |
|---|---|---|---|
| INTERNET | 必需 | 所有下载/流媒体/BT/搜索/网页功能 | 无法联网下载 |
| ACCESS_NETWORK_STATE / ACCESS_WIFI_STATE | 必需 | 区分 Wi-Fi/蜂窝/无网，执行仅 Wi-Fi 与限速策略 | 默认按 Wi-Fi 策略 |
| FOREGROUND_SERVICE + DATA_SYNC | 必需 | 后台下载常驻通知与保活 | 退到后台可能被系统暂停 |
| POST_NOTIFICATIONS | 可选 | 进度/完成/失败通知 | 应用内任务列表仍可见 |
| READ_MEDIA_* / READ_EXTERNAL_STORAGE | 可选 | 媒体库/文件选择 | 使用系统文件选择器（SAF）仍可下载与打开 |
| RECORD_AUDIO | 可选 | 仅录制兜底音频 | 录制备选为无音频或不可用 |
| USE_BIOMETRIC | 可选 | 私密空间生物识别 | 使用密码解锁 |
| REQUEST_INSTALL_PACKAGES | 可选 | 打开已下载 APK | 无法直接调起安装器 |

不申请：通讯录、短信、通话记录、精确位置、后台读取剪贴板（Android 10+ 仅前台读取）。
