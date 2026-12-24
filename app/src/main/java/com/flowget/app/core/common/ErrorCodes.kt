package com.flowget.app.core.common

/** 统一错误码：模块前缀 + 4 位数字（ENG/BT/BRW/NET/PLY/FM/TASK/SYS）。 */
enum class ErrorCode(val code: String, val title: String, val suggestion: String) {
    // ENG 1xxx
    ENG_NETWORK("ENG-1001", "网络异常", "请检查网络连接后重试"),
    ENG_TIMEOUT("ENG-1002", "连接超时", "稍后重试或更换网络"),
    ENG_RANGE_UNSUPPORTED("ENG-1003", "服务器不支持分段", "已自动切换单线程下载"),
    ENG_AUTH("ENG-1004", "鉴权失效", "请更新 Cookie 或请求头"),
    ENG_NOT_FOUND("ENG-1005", "资源失效", "链接可能已过期或被删除"),
    ENG_NO_SPACE("ENG-1006", "存储空间不足", "请清理存储后重试"),
    ENG_SERVER_REJECT("ENG-1007", "服务器拒绝", "服务器返回错误状态，请稍后重试"),
    ENG_IO("ENG-1008", "写入失败", "请检查存储权限与剩余空间"),
    ENG_CHECKSUM("ENG-1009", "文件校验失败", "文件可能损坏，请重新下载"),
    ENG_FTP("ENG-1010", "FTP 连接失败", "请检查地址、端口与登录凭据"),
    ENG_UNKNOWN("ENG-1099", "未知错误", "请查看日志或重新下载"),
    // BT 2xxx
    BT_ENGINE_UNAVAILABLE("BT-2001", "BT 引擎不可用", "请确认设备架构受支持"),
    BT_PARSE("BT-2002", "种子/磁力解析失败", "请检查链接或种子文件是否完整"),
    BT_METADATA_TIMEOUT("BT-2003", "获取元数据超时", "请检查网络或稍后重试"),
    BT_STORAGE("BT-2004", "BT 存储失败", "请检查存储空间与目录权限"),
    BT_ADD("BT-2005", "添加 BT 任务失败", "请重试或更换种子"),
    // BRW 3xxx
    BRW_PARSE("BRW-3001", "媒体解析失败", "请尝试普通嗅探或录制兜底"),
    BRW_HLS("BRW-3002", "HLS 解析失败", "请检查 m3u8 地址是否可访问"),
    BRW_DASH("BRW-3003", "DASH 解析失败", "请检查 mpd 地址是否可访问"),
    BRW_PROTECTED("BRW-3004", "受保护内容不可下载", "DRM/加密内容受版权保护，仅支持播放"),
    BRW_NO_MEDIA("BRW-3005", "未发现可下载媒体", "请播放页面媒体后重试"),
    BRW_SHORTVIDEO("BRW-3006", "短视频解析失败", "平台可能更新，请尝试嗅探或录制"),
    // NET 4xxx
    NET_UNSUPPORTED("NET-4001", "不支持的网盘链接", "目前支持百度/夸克/阿里/115/天翼等分享链接"),
    NET_NEED_PASSWORD("NET-4002", "需要提取码", "请输入正确的提取码后重试"),
    NET_LOGIN_REQUIRED("NET-4003", "需要登录授权", "请在官方授权页登录后重试"),
    NET_LIMITED("NET-4004", "网盘访问受限", "请在官方通道内操作，不绕过访问限制"),
    // PLY 5xxx
    PLY_NO_DATA("PLY-5001", "可播放数据不足", "请等待缓冲后再试"),
    PLY_PLAY_FAILED("PLY-5002", "播放失败", "文件可能损坏或格式不受支持"),
    PLY_DRM("PLY-5003", "DRM 内容受保护", "不支持破解受保护内容"),
    // FM 6xxx
    FM_VAULT_LOCKED("FM-6001", "私密空间已锁定", "请先验证密码或生物识别"),
    FM_VAULT_AUTH("FM-6002", "验证失败", "请检查密码"),
    FM_EXTRACT("FM-6003", "解压失败", "请检查压缩包是否完整或密码是否正确"),
    FM_HASH("FM-6004", "校验失败", "文件无法读取"),
    FM_IO_ERROR("FM-6005", "文件操作失败", "请检查文件与存储空间后重试"),
    // TASK 7xxx
    TASK_NOT_FOUND("TASK-7001", "任务不存在", "任务可能已被删除"),
    TASK_INVALID_STATE("TASK-7002", "任务状态不允许该操作", "请刷新任务状态"),
    TASK_PARSE_LINK("TASK-7003", "链接无法识别", "请检查链接格式"),
    // SYS 9xxx
    SYS_PERMISSION("SYS-9001", "缺少必要权限", "请在系统设置中授予权限"),
    SYS_UNKNOWN("SYS-9999", "系统错误", "请稍后重试")
}

sealed class FlowResult<out T> {
    data class Success<T>(val data: T) : FlowResult<T>()
    data class Failure(val code: ErrorCode, val detail: String? = null) : FlowResult<Nothing>()
    data object Cancelled : FlowResult<Nothing>()

    val isSuccess: Boolean get() = this is Success
    fun getOrNull(): T? = (this as? Success)?.data
    fun errorOrNull(): ErrorCode? = (this as? Failure)?.code
}
