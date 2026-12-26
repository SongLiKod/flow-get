package com.flowget.app.core.api

import com.flowget.app.core.common.ErrorCode
import com.flowget.app.core.common.FlowResult
import com.flowget.app.core.common.HeadersJson
import com.flowget.app.core.common.IdGenerator
import com.flowget.app.core.network.HttpClientFactory
import com.flowget.app.data.settings.AppSettings
import com.flowget.app.data.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

object ApiCategories {
    const val VIDEO = "VIDEO"
    const val NETDISK = "NETDISK"
    const val SUBTITLE = "SUBTITLE"
    const val IMAGE = "IMAGE"
    const val SEARCH = "SEARCH"
    const val ENGINE = "ENGINE"
    const val INDEX = "INDEX"
    const val OTHER = "OTHER"

    val all = listOf(
        VIDEO to "视频解析",
        NETDISK to "网盘解析",
        SUBTITLE to "字幕搜索",
        IMAGE to "以图搜源",
        SEARCH to "搜索目录",
        ENGINE to "搜索引擎",
        INDEX to "BT索引",
        OTHER to "其他"
    )

    fun isValid(category: String): Boolean = all.any { it.first == category }
    fun label(category: String): String = all.firstOrNull { it.first == category }?.second ?: "其他"
}

data class ApiConfig(
    val id: String,
    val name: String,
    val category: String,
    val provider: String = "",
    val domains: String = "",
    val method: String = "GET", // GET / POST / PAGE
    val endpointTemplate: String = "",
    val headersJson: String = "",
    val bodyTemplate: String = "",
    val enabled: Boolean = true,
    val builtin: Boolean = false,
    val description: String = "",
    val sortOrder: Int = 0,
    val updatedAt: Long = System.currentTimeMillis()
)

/** 统一 API 配置中心：持久化在 DataStore，支持增删改、默认恢复与运行时读取。 */
class ApiConfigRepository(private val settingsRepo: SettingsRepository) {
    @Volatile private var cache: List<ApiConfig> = emptyList()

    fun defaults(settings: AppSettings): List<ApiConfig> = videoDefaults() + listOf(
        ApiConfig(
            id = "builtin_netdisk_page",
            name = "内置网盘页面解析",
            category = ApiCategories.NETDISK,
            provider = "page",
            domains = "pan.baidu.com, pan.quark.cn, alipan.com, 115.com, cloud.189.cn, lanzou.com",
            method = "GET",
            endpointTemplate = "{url}",
            enabled = true,
            builtin = true,
            description = "请求分享页并解析文件列表/直链；默认 {url}（已带提取码），可改为代理/解析接口；变量：{url} {url_raw} {share_url} {code} {pwd} {provider}",
            sortOrder = 0
        ),
        ApiConfig(
            id = "builtin_subtitle_search",
            name = "在线字幕搜索接口",
            category = ApiCategories.SUBTITLE,
            provider = "",
            method = "GET",
            endpointTemplate = settings.subtitleSearchUrl,
            enabled = true,
            builtin = true,
            description = "可使用变量：{query}",
            sortOrder = 0
        ),
        ApiConfig(
            id = "builtin_image_search",
            name = "远程以图搜源接口",
            category = ApiCategories.IMAGE,
            provider = "",
            method = "POST",
            endpointTemplate = settings.remoteImageSearchUrl,
            enabled = true,
            builtin = true,
            description = "POST multipart image，返回 results[]",
            sortOrder = 0
        ),
        ApiConfig(
            id = "builtin_search_catalog",
            name = "在线搜索源目录",
            category = ApiCategories.SEARCH,
            provider = "",
            method = "GET",
            endpointTemplate = settings.searchSourceCatalogUrl,
            enabled = true,
            builtin = true,
            description = "JSON 搜索源目录 URL",
            sortOrder = 0
        ),
        ApiConfig(
            id = "builtin_search_bing",
            name = "Bing 网页搜索",
            category = ApiCategories.ENGINE,
            provider = "bing",
            method = "GET",
            endpointTemplate = "https://www.bing.com/search?q={query}&first={first}&count=20",
            enabled = true,
            builtin = true,
            description = "变量：{query} {page} {start} {first}",
            sortOrder = 1
        ),
        ApiConfig(
            id = "builtin_search_so",
            name = "360 网页搜索",
            category = ApiCategories.ENGINE,
            provider = "so",
            method = "GET",
            endpointTemplate = "https://www.so.com/s?q={query}&pn={page}",
            enabled = true,
            builtin = true,
            description = "变量：{query} {page}",
            sortOrder = 2
        ),
        ApiConfig(
            id = "builtin_search_baidu",
            name = "百度网页搜索",
            category = ApiCategories.ENGINE,
            provider = "baidu",
            method = "GET",
            endpointTemplate = "https://www.baidu.com/s?wd={query}&pn={start}&rn=20",
            enabled = true,
            builtin = true,
            description = "变量：{query} {page} {start}",
            sortOrder = 3
        ),
        ApiConfig(
            id = "builtin_search_google",
            name = "Google 网页搜索",
            category = ApiCategories.ENGINE,
            provider = "google",
            method = "GET",
            endpointTemplate = "https://www.google.com/search?q={query}&num=20&start={start}",
            enabled = true,
            builtin = true,
            description = "变量：{query} {page} {start}",
            sortOrder = 4
        ),
        ApiConfig(
            id = "builtin_search_ddg",
            name = "DuckDuckGo 网页搜索",
            category = ApiCategories.ENGINE,
            provider = "duckduckgo",
            method = "GET",
            endpointTemplate = "https://html.duckduckgo.com/html/?q={query}&s={start}",
            enabled = true,
            builtin = true,
            description = "变量：{query} {page} {start}",
            sortOrder = 5
        ),
        ApiConfig(
            id = "builtin_search_bing_rss",
            name = "Bing RSS 搜索",
            category = ApiCategories.ENGINE,
            provider = "bing_rss",
            method = "GET",
            endpointTemplate = "https://www.bing.com/search?format=rss&q={query}&first={first}",
            enabled = true,
            builtin = true,
            description = "变量：{query} {page} {first}",
            sortOrder = 6
        ),
        ApiConfig(
            id = "builtin_index_btdig",
            name = "BTDig 索引",
            category = ApiCategories.INDEX,
            provider = "bt_btdig",
            method = "GET",
            endpointTemplate = "https://btdig.com/search?q={query}&p={page0}",
            enabled = true,
            builtin = true,
            description = "变量：{query} {page} {page0}",
            sortOrder = 1
        ),
        ApiConfig(
            id = "builtin_index_bt4g",
            name = "BT4G 索引",
            category = ApiCategories.INDEX,
            provider = "bt_bt4g",
            method = "GET",
            endpointTemplate = "https://bt4gprx.com/search?q={query}&page={page}",
            enabled = true,
            builtin = true,
            description = "变量：{query} {page}",
            sortOrder = 2
        ),
        ApiConfig(
            id = "builtin_index_torrentkitty",
            name = "Torrent Kitty 索引",
            category = ApiCategories.INDEX,
            provider = "bt_torrentkitty",
            method = "GET",
            endpointTemplate = "https://www.torrentkitty.tv/search/{query}/",
            enabled = true,
            builtin = true,
            description = "变量：{query}",
            sortOrder = 3
        ),
        ApiConfig(
            id = "builtin_index_sukebei",
            name = "Sukebei Nyaa RSS",
            category = ApiCategories.INDEX,
            provider = "bt_sukebei",
            method = "GET",
            endpointTemplate = "https://sukebei.nyaa.si/?page=rss&q={query}&c=0_0&f=0",
            enabled = true,
            builtin = true,
            description = "变量：{query}",
            sortOrder = 4
        ),
        ApiConfig(
            id = "builtin_index_nyaa",
            name = "Nyaa RSS",
            category = ApiCategories.INDEX,
            provider = "bt_nyaa",
            method = "GET",
            endpointTemplate = "https://nyaa.si/?page=rss&q={query}&c=0_0&f=0",
            enabled = true,
            builtin = true,
            description = "变量：{query}",
            sortOrder = 5
        ),
        ApiConfig(
            id = "builtin_index_javdb",
            name = "JavDB 番号索引",
            category = ApiCategories.INDEX,
            provider = "bt_javdb",
            method = "GET",
            endpointTemplate = "https://javdb.com/search?q={query}&f=all",
            enabled = true,
            builtin = true,
            description = "变量：{query}",
            sortOrder = 6
        ),
        ApiConfig(
            id = "builtin_index_apibay",
            name = "apibay JSON 索引",
            category = ApiCategories.INDEX,
            provider = "bt_apibay",
            method = "GET",
            endpointTemplate = "https://apibay.org/q.php?q={query}",
            enabled = true,
            builtin = true,
            description = "变量：{query}",
            sortOrder = 7
        ),
        ApiConfig(
            id = "builtin_index_torrentscsv",
            name = "Torrents-CSV 索引",
            category = ApiCategories.INDEX,
            provider = "bt_torrentscsv",
            method = "GET",
            endpointTemplate = "https://torrents-csv.com/service/search?q={query}",
            enabled = true,
            builtin = true,
            description = "变量：{query}",
            sortOrder = 8
        )
    )

    fun parse(json: String): List<ApiConfig> {
        if (json.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            val out = mutableListOf<ApiConfig>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id").trim().ifBlank { IdGenerator.newId() }
                val name = o.optString("name").trim().ifBlank { "未命名 API" }
                val category = o.optString("category").trim().uppercase().takeIf { ApiCategories.isValid(it) } ?: ApiCategories.OTHER
                out.add(
                    ApiConfig(
                        id = id,
                        name = name,
                        category = category,
                        provider = o.optString("provider"),
                        domains = o.optString("domains"),
                        method = o.optString("method", "GET").uppercase().takeIf { it in setOf("GET", "POST", "PAGE") } ?: "GET",
                        endpointTemplate = o.optString("endpointTemplate"),
                        headersJson = o.optString("headersJson"),
                        bodyTemplate = o.optString("bodyTemplate"),
                        enabled = o.optBoolean("enabled", true),
                        builtin = o.optBoolean("builtin", false),
                        description = o.optString("description"),
                        sortOrder = o.optInt("sortOrder", 0),
                        updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                    )
                )
            }
            out.distinctBy { it.id }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun parseForUi(json: String, settings: AppSettings): List<ApiConfig> =
        if (json.isBlank()) defaults(settings) else migrateLegacy(parse(json), settings)

    /** 兼容旧版 PAGE 模式的内置页面解析：升级为可查看、可编辑的 GET {url} 配置。 */
    private fun migrateLegacy(list: List<ApiConfig>, settings: AppSettings): List<ApiConfig> {
        val defMap = defaults(settings).associateBy { it.id }
        val migrated = list.map { api ->
            if ((api.id == "builtin_video_page" || api.id == "builtin_netdisk_page") &&
                (api.method == "PAGE" || api.endpointTemplate.isBlank())
            ) {
                val def = defMap[api.id]
                api.copy(
                    method = "GET",
                    endpointTemplate = "{url}",
                    provider = api.provider.ifBlank { "page" },
                    domains = api.domains.ifBlank { def?.domains.orEmpty() },
                    description = def?.description ?: api.description
                )
            } else api
        }
        // 老版本升级：补齐新增的豆包/视频号细分 API 条目，避免设置里没有新条目可编辑
        val hasNewVideoApis = migrated.any {
            it.id == "builtin_doubao_share" || it.id == "builtin_wechat_parse_api"
        }
        if (hasNewVideoApis) return migrated
        val additions = defMap.values.filter {
            it.id.startsWith("builtin_doubao_") || it.id.startsWith("builtin_wechat_")
        }
        return migrated + additions
    }

    fun encode(list: List<ApiConfig>): String {
        val arr = JSONArray()
        list.forEach { a ->
            arr.put(JSONObject().apply {
                put("id", a.id)
                put("name", a.name)
                put("category", a.category)
                put("provider", a.provider)
                put("domains", a.domains)
                put("method", a.method)
                put("endpointTemplate", a.endpointTemplate)
                put("headersJson", a.headersJson)
                put("bodyTemplate", a.bodyTemplate)
                put("enabled", a.enabled)
                put("builtin", a.builtin)
                put("description", a.description)
                put("sortOrder", a.sortOrder)
                put("updatedAt", a.updatedAt)
            })
        }
        return arr.toString()
    }

    fun onSettings(settings: AppSettings) {
        cache = if (settings.apiConfigsJson.isBlank()) defaults(settings) else migrateLegacy(parse(settings.apiConfigsJson), settings)
    }

    fun cachedList(): List<ApiConfig> = cache

    fun cachedFirstEndpoint(category: String): String? =
        cache.filter { it.category == category && it.enabled && it.method != "PAGE" && it.endpointTemplate.isNotBlank() }
            .sortedWith(compareBy<ApiConfig> { it.sortOrder }.thenBy { it.name })
            .firstOrNull()?.endpointTemplate

    suspend fun ensureDefaults() {
        val s = settingsRepo.snapshot()
        if (s.apiConfigsJson.isBlank()) {
            saveAll(defaults(s))
        } else {
            val parsed = parse(s.apiConfigsJson)
            val migrated = migrateLegacy(parsed, s)
            cache = migrated
            if (migrated != parsed) saveAll(migrated)
        }
    }

    suspend fun listAll(): List<ApiConfig> {
        val s = settingsRepo.snapshot()
        val raw = if (s.apiConfigsJson.isBlank()) defaults(s) else parse(s.apiConfigsJson)
        val list = migrateLegacy(raw, s)
        cache = list
        return list
    }

    suspend fun enabled(category: String): List<ApiConfig> =
        listAll().filter { it.category == category && it.enabled }
            .sortedWith(compareBy<ApiConfig> { it.sortOrder }.thenBy { it.name })

    suspend fun firstEndpoint(category: String): String? =
        enabled(category).firstOrNull { it.method != "PAGE" && it.endpointTemplate.isNotBlank() }?.endpointTemplate

    fun validate(config: ApiConfig): String? {
        if (config.name.isBlank()) return "请填写 API 名称"
        if (!ApiCategories.isValid(config.category)) return "未知 API 分类"
        if (config.method != "PAGE") {
            val template = config.endpointTemplate.trim()
            if (template.isBlank()) return "请填写接口地址模板"
            val variableStart = listOf("{url}", "{url_raw}", "{share_url}", "{share_url_raw}", "{final_url}").any { template.startsWith(it) }
            if (!variableStart && !template.startsWith("http://", true) && !template.startsWith("https://", true)) {
                return "接口地址需以 http(s):// 或 {url} 等变量开头"
            }
        }
        if ((config.category == ApiCategories.ENGINE || config.category == ApiCategories.INDEX) && config.provider.isBlank()) {
            return "请填写功能绑定标识（provider）"
        }
        if (config.headersJson.isNotBlank() && HeadersJson.parseObject(config.headersJson) == null) {
            return "Headers 不是有效 JSON 对象"
        }
        return null
    }

    suspend fun add(config: ApiConfig): FlowResult<String> {
        validate(config)?.let { return FlowResult.Failure(ErrorCode.TASK_PARSE_LINK, it) }
        val list = listAll().toMutableList()
        val id = config.id.ifBlank { IdGenerator.newId() }
        if (list.any { it.id == id }) return FlowResult.Failure(ErrorCode.TASK_PARSE_LINK, "API 已存在")
        list.add(config.copy(id = id, updatedAt = System.currentTimeMillis()))
        saveAll(list)
        return FlowResult.Success(id)
    }

    suspend fun update(config: ApiConfig): FlowResult<Unit> {
        validate(config)?.let { return FlowResult.Failure(ErrorCode.TASK_PARSE_LINK, it) }
        val list = listAll().map { if (it.id == config.id) config.copy(updatedAt = System.currentTimeMillis()) else it }
        if (list.none { it.id == config.id }) return FlowResult.Failure(ErrorCode.TASK_PARSE_LINK, "API 不存在")
        saveAll(list)
        return FlowResult.Success(Unit)
    }

    suspend fun delete(id: String) {
        saveAll(listAll().filterNot { it.id == id })
    }

    suspend fun setEnabled(id: String, enabled: Boolean) {
        saveAll(listAll().map { if (it.id == id) it.copy(enabled = enabled, updatedAt = System.currentTimeMillis()) else it })
    }

    suspend fun resetDefaults() {
        val s = settingsRepo.snapshot()
        val custom = listAll().filterNot { it.builtin }
        saveAll(custom + defaults(s))
    }

    /** 重置单个 API 为默认配置（需要是内置默认条目）。 */
    suspend fun resetEntry(id: String): FlowResult<Unit> {
        val s = settingsRepo.snapshot()
        val def = defaults(s).firstOrNull { it.id == id }
            ?: return FlowResult.Failure(ErrorCode.TASK_PARSE_LINK, "该 API 没有默认配置")
        val list = listAll().toMutableList()
        val idx = list.indexOfFirst { it.id == id }
        if (idx >= 0) list[idx] = def else list.add(def)
        saveAll(list)
        return FlowResult.Success(Unit)
    }

    suspend fun upsertPrimaryEndpoint(
        category: String,
        preferredId: String,
        defaultName: String,
        endpoint: String,
        method: String = "GET",
        description: String = ""
    ) {
        val list = listAll().toMutableList()
        val idx = list.indexOfFirst { it.id == preferredId }.takeIf { it >= 0 }
            ?: list.indexOfFirst { it.category == category && it.builtin }.takeIf { it >= 0 }
        if (idx != null) {
            val old = list[idx]
            list[idx] = old.copy(endpointTemplate = endpoint.trim(), method = method, enabled = true, updatedAt = System.currentTimeMillis())
        } else {
            list.add(
                ApiConfig(
                    id = preferredId,
                    name = defaultName,
                    category = category,
                    method = method,
                    endpointTemplate = endpoint.trim(),
                    enabled = true,
                    builtin = preferredId.startsWith("builtin_"),
                    description = description,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
        saveAll(list)
    }

    suspend fun setCatalogUrl(url: String) =
        upsertPrimaryEndpoint(ApiCategories.SEARCH, "builtin_search_catalog", "在线搜索源目录", url, "GET", "JSON 搜索源目录 URL")

    private suspend fun saveAll(list: List<ApiConfig>) {
        val json = encode(list)
        val primarySubtitle = list.firstOrNull { it.category == ApiCategories.SUBTITLE && it.enabled && it.endpointTemplate.isNotBlank() }?.endpointTemplate ?: ""
        val primaryImage = list.firstOrNull { it.category == ApiCategories.IMAGE && it.enabled && it.endpointTemplate.isNotBlank() }?.endpointTemplate ?: ""
        val primaryCatalog = list.firstOrNull { it.category == ApiCategories.SEARCH && it.enabled && it.endpointTemplate.isNotBlank() }?.endpointTemplate ?: ""
        settingsRepo.update {
            it.copy(
                apiConfigsJson = json,
                subtitleSearchUrl = primarySubtitle,
                remoteImageSearchUrl = primaryImage,
                searchSourceCatalogUrl = primaryCatalog
            )
        }
        cache = list
    }

    fun matchesHost(config: ApiConfig, host: String): Boolean {
        val domains = config.domains.split(',', '，', ' ', ';', '\n').map { it.trim().lowercase() }.filter { it.isNotBlank() }
        if (domains.isEmpty()) return true
        val h = host.lowercase()
        return domains.any { d -> h == d || h.endsWith(".$d") || h.contains(d) }
    }

    companion object {
        /** 视频解析类内置 API；所有地址、请求头、请求体均可由 API 管理编辑。 */
        fun videoDefaults(): List<ApiConfig> = listOf(
            ApiConfig(
                id = "builtin_video_page",
                name = "内置短视频页面解析",
                category = ApiCategories.VIDEO,
                provider = "page",
                domains = "douyin.com, iesdouyin.com, kuaishou.com, chenzhongtech.com, gifshow.com, xiaohongshu.com, xhslink.com, bilibili.com, b23.tv, channels.weixin.qq.com, weixin.qq.com, doubao.com",
                method = "GET",
                endpointTemplate = "{url}",
                enabled = true,
                builtin = true,
                description = "请求分享页并解析视频直链；默认 {url}（变量为分享链接），可改为代理/镜像地址；变量：{url} {url_raw} {share_url}",
                sortOrder = 0
            ),
            ApiConfig(
                id = "builtin_doubao_share",
                name = "豆包视频分享信息",
                category = ApiCategories.VIDEO,
                provider = "doubao_share",
                domains = "doubao.com",
                method = "POST",
                endpointTemplate = "https://www.doubao.com/creativity/share/get_video_share_info",
                headersJson = """{"Origin":"https://www.doubao.com","Referer":"{url_raw}","Content-Type":"application/json; charset=utf-8"}""",
                bodyTemplate = """{"share_id":"{share_id}","vid":"{vid}","creation_id":""}""",
                enabled = true,
                builtin = true,
                description = "豆包视频分享信息接口；变量：{url} {url_raw} {share_id} {vid}",
                sortOrder = 1
            ),
            ApiConfig(
                id = "builtin_doubao_video_model",
                name = "豆包无水印视频模型",
                category = ApiCategories.VIDEO,
                provider = "doubao_video_model",
                domains = "doubao.com",
                method = "POST",
                endpointTemplate = "https://www.doubao.com/alice/resource/get_video_model",
                headersJson = """{"Origin":"https://www.doubao.com","Referer":"{url_raw}","Content-Type":"application/json; charset=utf-8"}""",
                bodyTemplate = """{"params":[{"uri":"{vid}"}]}""",
                enabled = true,
                builtin = true,
                description = "需浏览器登录豆包后使用；返回 fallback_api 再解密无水印直链；变量：{url} {url_raw} {vid}",
                sortOrder = 2
            ),
            ApiConfig(
                id = "builtin_doubao_play_info",
                name = "豆包无水印媒体信息",
                category = ApiCategories.VIDEO,
                provider = "doubao_play_info",
                domains = "doubao.com",
                method = "POST",
                endpointTemplate = "https://www.doubao.com/samantha/media/get_play_info?version_code=20800&language=zh-CN&device_platform=web&aid=497858&real_aid=497858&pkg_type=release_version&samantha_web=1&use-olympus-account=1",
                headersJson = """{"Origin":"https://www.doubao.com","Referer":"{url_raw}","Content-Type":"application/json; charset=utf-8"}""",
                bodyTemplate = """{"key":"{vid}"}""",
                enabled = true,
                builtin = true,
                description = "需浏览器登录豆包后使用；变量：{url} {url_raw} {vid}",
                sortOrder = 3
            ),
            ApiConfig(
                id = "builtin_doubao_no_watermark",
                name = "豆包无水印资源兜底",
                category = ApiCategories.VIDEO,
                provider = "doubao_no_watermark",
                domains = "doubao.com",
                method = "POST",
                endpointTemplate = "https://www.doubao.com/creativity/resource/get_without_watermark",
                headersJson = """{"Origin":"https://www.doubao.com","Referer":"{url_raw}","Content-Type":"application/json; charset=utf-8"}""",
                bodyTemplate = """{"uris":["{uri}"],"uri":"{uri}","vid":"{vid}","uri_format_map":{"{uri}":"mp4"}}""",
                enabled = true,
                builtin = true,
                description = "需浏览器登录豆包后使用；变量：{url} {url_raw} {vid} {uri}",
                sortOrder = 4
            ),
            ApiConfig(
                id = "builtin_wechat_parse_api",
                name = "视频号第三方解析 API",
                category = ApiCategories.VIDEO,
                provider = "wechat_parse",
                domains = "weixin.qq.com, channels.weixin.qq.com",
                method = "POST",
                endpointTemplate = "https://sph.litao.workers.dev/api/fetch_video_profile",
                headersJson = """{"Content-Type":"application/json; charset=utf-8","Accept":"application/json, text/plain, */*"}""",
                bodyTemplate = """{"url":"{url_raw}"}""",
                enabled = true,
                builtin = true,
                description = "直接返回视频号直链的第三方解析接口，可替换为任意可用服务；变量：{url} {url_raw} {short_id}；兼容 feedInfo.h264VideoInfo/h265VideoInfo/videoUrl 与 video_url/play_url 等字段",
                sortOrder = 1
            ),
            ApiConfig(
                id = "builtin_wechat_preview_api",
                name = "视频号公开预览接口",
                category = ApiCategories.VIDEO,
                provider = "wechat_preview",
                domains = "weixin.qq.com, channels.weixin.qq.com",
                method = "POST",
                endpointTemplate = "https://channels.weixin.qq.com/finder-preview/api/feed/get_feed_info",
                headersJson = """{"Origin":"https://channels.weixin.qq.com","Referer":"{referer_raw}","Content-Type":"application/json; charset=utf-8","Accept":"application/json, text/plain, */*"}""",
                bodyTemplate = """{"baseReq":{"generalToken":"{token}"},"shortUri":"{short_id}"}""",
                enabled = true,
                builtin = true,
                description = "视频号公开预览/Feed 接口；变量：{url} {url_raw} {short_id} {token} {export_id} {referer_raw}",
                sortOrder = 2
            ),
            ApiConfig(
                id = "builtin_wechat_feed_api",
                name = "视频号凭证 Feed 接口",
                category = ApiCategories.VIDEO,
                provider = "wechat_feed",
                domains = "weixin.qq.com, channels.weixin.qq.com",
                method = "POST",
                endpointTemplate = "https://channels.weixin.qq.com/finder-preview/api/feed/get_feed_info",
                headersJson = """{"Origin":"https://channels.weixin.qq.com","Referer":"{referer_raw}","Content-Type":"application/json; charset=utf-8","Accept":"application/json, text/plain, */*"}""",
                bodyTemplate = """{"baseReq":{"generalToken":"{token}"},"exportId":"{export_id}"}""",
                enabled = true,
                builtin = true,
                description = "携带元宝临时凭证请求视频号 Feed；变量：{url} {url_raw} {short_id} {token} {export_id} {referer_raw}",
                sortOrder = 3
            ),
            ApiConfig(
                id = "builtin_wechat_yuanbao",
                name = "视频号元宝解析接口",
                category = ApiCategories.VIDEO,
                provider = "wechat_yuanbao",
                domains = "weixin.qq.com, channels.weixin.qq.com",
                method = "POST",
                endpointTemplate = "https://yuanbao.tencent.com/api/weixin/get_parse_result",
                headersJson = """{"Origin":"https://yuanbao.tencent.com","Referer":"https://yuanbao.tencent.com/chat","Accept":"application/json, text/plain, */*","Content-Type":"application/json; charset=utf-8","X-Requested-With":"XMLHttpRequest","X-Source":"web","X-Platform":"mac","X-Language":"zh-CN"}""",
                bodyTemplate = """{"type":"video_channel_url","url":"{url_raw}","scene":1}""",
                enabled = true,
                builtin = true,
                description = "需内置浏览器登录元宝后使用（自动附带 Cookie）；变量：{url} {url_raw} {short_id}",
                sortOrder = 4
            )
        )

        fun videoDefault(id: String): ApiConfig? = videoDefaults().firstOrNull { it.id == id }
    }
}

data class ApiHttpResponse(val code: Int, val body: String)

/** 通用 API HTTP 执行器：支持 GET/POST、模板变量、自定义请求头与请求体。 */
object ApiHttp {
    private val client get() = HttpClientFactory.create(connectTimeoutSec = 8, readTimeoutSec = 20)

    fun render(template: String, vars: Map<String, String>): String {
        var out = template
        vars.forEach { (k, v) ->
            out = out.replace("{$k}", URLEncoder.encode(v, "UTF-8"))
        }
        vars.forEach { (k, v) ->
            out = out.replace("{${k}_raw}", v)
        }
        return out
    }

    suspend fun execute(
        api: ApiConfig,
        vars: Map<String, String>,
        extraHeaders: Map<String, String> = emptyMap()
    ): ApiHttpResponse = withContext(Dispatchers.IO) {
        val url = render(api.endpointTemplate, vars)
        val customHeaders = HeadersJson.parseObject(api.headersJson)
        val method = api.method.uppercase()
        val builder = Request.Builder().url(url)
        val renderedHeaders = mutableMapOf<String, String>()
        customHeaders?.keys()?.forEach { key ->
            val value = customHeaders.optString(key)
            if (key.isNotBlank() && value.isNotBlank()) renderedHeaders[key] = render(value, vars)
        }
        val contentType = renderedHeaders.entries.firstOrNull { it.key.equals("Content-Type", true) }?.value
            ?.takeIf { it.isNotBlank() } ?: "application/json; charset=utf-8"
        if (method == "POST") {
            val bodyText = render(api.bodyTemplate, vars)
            builder.post(bodyText.toRequestBody(contentType.toMediaType()))
        } else {
            builder.get()
        }
        if (renderedHeaders.keys.none { it.equals("User-Agent", true) }) {
            builder.header("User-Agent", HttpClientFactory.currentUserAgent())
        }
        if (renderedHeaders.keys.none { it.equals("Accept", true) }) {
            builder.header("Accept", "application/json,text/html,*/*")
        }
        if (renderedHeaders.keys.none { it.equals("Accept-Encoding", true) }) {
            builder.header("Accept-Encoding", "identity")
        }
        renderedHeaders.forEach { (key, value) -> builder.header(key, value) }
        extraHeaders.forEach { (key, value) -> if (value.isNotBlank()) builder.header(key, value) }
        client.newCall(builder.build()).execute().use { resp ->
            val text = resp.body?.string().orEmpty().take(2_000_000)
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            ApiHttpResponse(resp.code, text)
        }
    }
}
