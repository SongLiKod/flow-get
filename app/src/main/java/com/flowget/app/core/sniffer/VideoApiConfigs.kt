package com.flowget.app.core.sniffer

import com.flowget.app.core.api.ApiCategories
import com.flowget.app.core.api.ApiConfig
import com.flowget.app.core.api.ApiConfigRepository

/** 加载视频解析相关 API 配置：内置默认值 + API 管理中的用户修改，确保所有接口地址/请求体可编辑。 */
internal suspend fun loadVideoApiConfigs(apiRepo: ApiConfigRepository?): Map<String, ApiConfig> {
    val map = ApiConfigRepository.videoDefaults().associateBy { it.id }.toMutableMap()
    val stored = try {
        apiRepo?.listAll().orEmpty()
    } catch (_: Throwable) {
        emptyList()
    }
    stored.filter { it.category == ApiCategories.VIDEO && it.id.startsWith("builtin_") }
        .forEach { map[it.id] = it }
    return map
}
