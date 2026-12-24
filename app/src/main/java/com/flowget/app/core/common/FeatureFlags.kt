package com.flowget.app.core.common

/** 本地特性开关：站点适配、降级策略。 */
object FeatureFlags {
    var shortVideoAdaptersEnabled = true
    var aigcExtractorEnabled = true
    var liveRecordEnabled = true
    var screenRecordFallbackEnabled = true
    var btEngineEnabled = true
    var imageSearchRemoteEnabled = true
    var trackerBlockingEnabled = true

    private val overrides = mutableMapOf<String, Boolean>()
    fun set(name: String, enabled: Boolean) { overrides[name] = enabled }
    fun isEnabled(name: String): Boolean = overrides[name] ?: when (name) {
        "short_video" -> shortVideoAdaptersEnabled
        "aigc" -> aigcExtractorEnabled
        "live_record" -> liveRecordEnabled
        "screen_record" -> screenRecordFallbackEnabled
        "bt" -> btEngineEnabled
        "image_search_remote" -> imageSearchRemoteEnabled
        "tracker_block" -> trackerBlockingEnabled
        else -> true
    }
}
