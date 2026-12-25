package com.flowget.app.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.flowget.app.core.network.NetworkType
import com.flowget.app.core.network.ProxyConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "flowget_settings")

data class AppSettings(
    // 下载
    val downloadDir: String = "",
    val saveByType: Boolean = true,
    val threads: Int = 8,
    val concurrentTasks: Int = 3,
    val retryCount: Int = 5,
    val retryIntervalMs: Long = 1000,
    val autoOpen: Boolean = false,
    val autoCleanParts: Boolean = true,
    val globalSpeedLimit: Long = 0,
    val wifiSpeedLimit: Long = 0,
    val cellularSpeedLimit: Long = 0,
    val wifiOnly: Boolean = false,
    val mobileWarning: Boolean = true,
    val clipboardDetect: Boolean = true,
    val defaultChecksumAlgo: String = "",
    // BT
    val btSequentialDefault: Boolean = false,
    val btSeedingEnabled: Boolean = false,
    val btSeedRatioLimit: Double = 1.0,
    val btSeedTimeLimitMin: Int = 30,
    val btUploadLimit: Long = 0,
    val btDhtEnabled: Boolean = true,
    val btPexEnabled: Boolean = true,
    val btLpdEnabled: Boolean = true,
    val btPort: Int = 6881,
    val btEncryption: String = "prefer",
    // 浏览器
    val searchEngine: String = "bing",
    val browserIncognito: Boolean = false,
    val browserUserAgent: String = "",
    val browserBlockTrackers: Boolean = true,
    val browserConfirmDownload: Boolean = true,
    val browserCustomHome: String = "",
    // 通知与后台
    val notifyEnabled: Boolean = true,
    val backgroundKeepAlive: Boolean = true,
    val pauseOnLowBattery: Boolean = false,
    val seedOnlyChargingWifi: Boolean = false,
    // 外观
    val theme: String = "system",
    val dynamicColor: Boolean = true,
    val fontScale: Float = 1.0f,
    val language: String = "zh",
    // 隐私与搜源
    val disabledBuiltinSources: Set<String> = emptySet(),
    val searchSourceCatalogUrl: String = "",
    val apiConfigsJson: String = "",
    val imageUploadConsent: Boolean = false,
    val imageCacheAutoDeleteDays: Int = 7,
    val remoteImageSearchUrl: String = "",
    val trackerBlocklistEnabled: Boolean = true,
    // 合规
    val onboardingDone: Boolean = false,
    val privacyAccepted: Boolean = false,
    // 播放
    val playerAutoPlay: Boolean = true,
    val subtitleSize: Float = 1.0f,
    val subtitlePosition: Int = 90,
    val subtitleColor: String = "#FFFFFFFF",
    val subtitleSearchUrl: String = "",
    val recordDurationLimitSec: Int = 300,
    // 代理
    val proxyEnabled: Boolean = false,
    val proxyType: String = "HTTP",
    val proxyHost: String = "",
    val proxyPort: Int = 0,
    val proxyUser: String = "",
    val proxyPass: String = ""
)

class SettingsRepository(private val context: Context) {
    private object Keys {
        val downloadDir = stringPreferencesKey("download_dir")
        val saveByType = booleanPreferencesKey("save_by_type")
        val threads = intPreferencesKey("threads")
        val concurrentTasks = intPreferencesKey("concurrent_tasks")
        val retryCount = intPreferencesKey("retry_count")
        val retryIntervalMs = longPreferencesKey("retry_interval_ms")
        val autoOpen = booleanPreferencesKey("auto_open")
        val autoCleanParts = booleanPreferencesKey("auto_clean_parts")
        val globalSpeedLimit = longPreferencesKey("global_speed_limit")
        val wifiSpeedLimit = longPreferencesKey("wifi_speed_limit")
        val cellularSpeedLimit = longPreferencesKey("cellular_speed_limit")
        val wifiOnly = booleanPreferencesKey("wifi_only")
        val mobileWarning = booleanPreferencesKey("mobile_warning")
        val clipboardDetect = booleanPreferencesKey("clipboard_detect")
        val defaultChecksumAlgo = stringPreferencesKey("default_checksum_algo")
        val btSequentialDefault = booleanPreferencesKey("bt_seq_default")
        val btSeedingEnabled = booleanPreferencesKey("bt_seeding_enabled")
        val btSeedRatioLimit = doublePreferencesKey("bt_seed_ratio")
        val btSeedTimeLimitMin = intPreferencesKey("bt_seed_time_min")
        val btUploadLimit = longPreferencesKey("bt_upload_limit")
        val btDhtEnabled = booleanPreferencesKey("bt_dht")
        val btPexEnabled = booleanPreferencesKey("bt_pex")
        val btLpdEnabled = booleanPreferencesKey("bt_lpd")
        val btPort = intPreferencesKey("bt_port")
        val btEncryption = stringPreferencesKey("bt_encryption")
        val searchEngine = stringPreferencesKey("search_engine")
        val browserIncognito = booleanPreferencesKey("browser_incognito")
        val browserUserAgent = stringPreferencesKey("browser_ua")
        val browserBlockTrackers = booleanPreferencesKey("browser_block_trackers")
        val browserConfirmDownload = booleanPreferencesKey("browser_confirm_download")
        val browserCustomHome = stringPreferencesKey("browser_home")
        val notifyEnabled = booleanPreferencesKey("notify_enabled")
        val backgroundKeepAlive = booleanPreferencesKey("background_keepalive")
        val pauseOnLowBattery = booleanPreferencesKey("pause_low_battery")
        val seedOnlyChargingWifi = booleanPreferencesKey("seed_charging_wifi")
        val theme = stringPreferencesKey("theme")
        val dynamicColor = booleanPreferencesKey("dynamic_color")
        val fontScale = floatPreferencesKey("font_scale")
        val language = stringPreferencesKey("language")
        val disabledBuiltinSources = stringSetPreferencesKey("disabled_builtin_sources")
        val searchSourceCatalogUrl = stringPreferencesKey("search_source_catalog_url")
        val apiConfigsJson = stringPreferencesKey("api_configs_json")
        val imageUploadConsent = booleanPreferencesKey("image_upload_consent")
        val imageCacheAutoDeleteDays = intPreferencesKey("image_cache_days")
        val remoteImageSearchUrl = stringPreferencesKey("remote_image_search_url")
        val trackerBlocklistEnabled = booleanPreferencesKey("tracker_blocklist")
        val onboardingDone = booleanPreferencesKey("onboarding_done")
        val privacyAccepted = booleanPreferencesKey("privacy_accepted")
        val playerAutoPlay = booleanPreferencesKey("player_autoplay")
        val subtitleSize = floatPreferencesKey("subtitle_size")
        val subtitlePosition = intPreferencesKey("subtitle_position")
        val subtitleColor = stringPreferencesKey("subtitle_color")
        val subtitleSearchUrl = stringPreferencesKey("subtitle_search_url")
        val recordDurationLimitSec = intPreferencesKey("record_duration_limit")
        val proxyEnabled = booleanPreferencesKey("proxy_enabled")
        val proxyType = stringPreferencesKey("proxy_type")
        val proxyHost = stringPreferencesKey("proxy_host")
        val proxyPort = intPreferencesKey("proxy_port")
        val proxyUser = stringPreferencesKey("proxy_user")
        val proxyPass = stringPreferencesKey("proxy_pass")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { p ->
        val d = AppSettings()
        AppSettings(
            downloadDir = p[Keys.downloadDir] ?: d.downloadDir,
            saveByType = p[Keys.saveByType] ?: d.saveByType,
            threads = p[Keys.threads] ?: d.threads,
            concurrentTasks = p[Keys.concurrentTasks] ?: d.concurrentTasks,
            retryCount = p[Keys.retryCount] ?: d.retryCount,
            retryIntervalMs = p[Keys.retryIntervalMs] ?: d.retryIntervalMs,
            autoOpen = p[Keys.autoOpen] ?: d.autoOpen,
            autoCleanParts = p[Keys.autoCleanParts] ?: d.autoCleanParts,
            globalSpeedLimit = p[Keys.globalSpeedLimit] ?: d.globalSpeedLimit,
            wifiSpeedLimit = p[Keys.wifiSpeedLimit] ?: d.wifiSpeedLimit,
            cellularSpeedLimit = p[Keys.cellularSpeedLimit] ?: d.cellularSpeedLimit,
            wifiOnly = p[Keys.wifiOnly] ?: d.wifiOnly,
            mobileWarning = p[Keys.mobileWarning] ?: d.mobileWarning,
            clipboardDetect = p[Keys.clipboardDetect] ?: d.clipboardDetect,
            defaultChecksumAlgo = p[Keys.defaultChecksumAlgo] ?: d.defaultChecksumAlgo,
            btSequentialDefault = p[Keys.btSequentialDefault] ?: d.btSequentialDefault,
            btSeedingEnabled = p[Keys.btSeedingEnabled] ?: d.btSeedingEnabled,
            btSeedRatioLimit = p[Keys.btSeedRatioLimit] ?: d.btSeedRatioLimit,
            btSeedTimeLimitMin = p[Keys.btSeedTimeLimitMin] ?: d.btSeedTimeLimitMin,
            btUploadLimit = p[Keys.btUploadLimit] ?: d.btUploadLimit,
            btDhtEnabled = p[Keys.btDhtEnabled] ?: d.btDhtEnabled,
            btPexEnabled = p[Keys.btPexEnabled] ?: d.btPexEnabled,
            btLpdEnabled = p[Keys.btLpdEnabled] ?: d.btLpdEnabled,
            btPort = p[Keys.btPort] ?: d.btPort,
            btEncryption = p[Keys.btEncryption] ?: d.btEncryption,
            searchEngine = p[Keys.searchEngine] ?: d.searchEngine,
            browserIncognito = p[Keys.browserIncognito] ?: d.browserIncognito,
            browserUserAgent = p[Keys.browserUserAgent] ?: d.browserUserAgent,
            browserBlockTrackers = p[Keys.browserBlockTrackers] ?: d.browserBlockTrackers,
            browserConfirmDownload = p[Keys.browserConfirmDownload] ?: d.browserConfirmDownload,
            browserCustomHome = p[Keys.browserCustomHome] ?: d.browserCustomHome,
            notifyEnabled = p[Keys.notifyEnabled] ?: d.notifyEnabled,
            backgroundKeepAlive = p[Keys.backgroundKeepAlive] ?: d.backgroundKeepAlive,
            pauseOnLowBattery = p[Keys.pauseOnLowBattery] ?: d.pauseOnLowBattery,
            seedOnlyChargingWifi = p[Keys.seedOnlyChargingWifi] ?: d.seedOnlyChargingWifi,
            theme = p[Keys.theme] ?: d.theme,
            dynamicColor = p[Keys.dynamicColor] ?: d.dynamicColor,
            fontScale = p[Keys.fontScale] ?: d.fontScale,
            language = p[Keys.language] ?: d.language,
            disabledBuiltinSources = p[Keys.disabledBuiltinSources] ?: d.disabledBuiltinSources,
            searchSourceCatalogUrl = p[Keys.searchSourceCatalogUrl] ?: d.searchSourceCatalogUrl,
            apiConfigsJson = p[Keys.apiConfigsJson] ?: d.apiConfigsJson,
            imageUploadConsent = p[Keys.imageUploadConsent] ?: d.imageUploadConsent,
            imageCacheAutoDeleteDays = p[Keys.imageCacheAutoDeleteDays] ?: d.imageCacheAutoDeleteDays,
            remoteImageSearchUrl = p[Keys.remoteImageSearchUrl] ?: d.remoteImageSearchUrl,
            trackerBlocklistEnabled = p[Keys.trackerBlocklistEnabled] ?: d.trackerBlocklistEnabled,
            onboardingDone = p[Keys.onboardingDone] ?: d.onboardingDone,
            privacyAccepted = p[Keys.privacyAccepted] ?: d.privacyAccepted,
            playerAutoPlay = p[Keys.playerAutoPlay] ?: d.playerAutoPlay,
            subtitleSize = p[Keys.subtitleSize] ?: d.subtitleSize,
            subtitlePosition = p[Keys.subtitlePosition] ?: d.subtitlePosition,
            subtitleColor = p[Keys.subtitleColor] ?: d.subtitleColor,
            subtitleSearchUrl = p[Keys.subtitleSearchUrl] ?: d.subtitleSearchUrl,
            recordDurationLimitSec = p[Keys.recordDurationLimitSec] ?: d.recordDurationLimitSec,
            proxyEnabled = p[Keys.proxyEnabled] ?: d.proxyEnabled,
            proxyType = p[Keys.proxyType] ?: d.proxyType,
            proxyHost = p[Keys.proxyHost] ?: d.proxyHost,
            proxyPort = p[Keys.proxyPort] ?: d.proxyPort,
            proxyUser = p[Keys.proxyUser] ?: d.proxyUser,
            proxyPass = p[Keys.proxyPass] ?: d.proxyPass
        )
    }

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        val current = settingsSnapshot()
        val next = transform(current)
        context.dataStore.edit { p ->
            p[Keys.downloadDir] = next.downloadDir
            p[Keys.saveByType] = next.saveByType
            p[Keys.threads] = next.threads.coerceIn(1, 16)
            p[Keys.concurrentTasks] = next.concurrentTasks.coerceIn(1, 16)
            p[Keys.retryCount] = next.retryCount.coerceIn(0, 30)
            p[Keys.retryIntervalMs] = next.retryIntervalMs
            p[Keys.autoOpen] = next.autoOpen
            p[Keys.autoCleanParts] = next.autoCleanParts
            p[Keys.globalSpeedLimit] = next.globalSpeedLimit
            p[Keys.wifiSpeedLimit] = next.wifiSpeedLimit
            p[Keys.cellularSpeedLimit] = next.cellularSpeedLimit
            p[Keys.wifiOnly] = next.wifiOnly
            p[Keys.mobileWarning] = next.mobileWarning
            p[Keys.clipboardDetect] = next.clipboardDetect
            p[Keys.defaultChecksumAlgo] = next.defaultChecksumAlgo
            p[Keys.btSequentialDefault] = next.btSequentialDefault
            p[Keys.btSeedingEnabled] = next.btSeedingEnabled
            p[Keys.btSeedRatioLimit] = next.btSeedRatioLimit
            p[Keys.btSeedTimeLimitMin] = next.btSeedTimeLimitMin
            p[Keys.btUploadLimit] = next.btUploadLimit
            p[Keys.btDhtEnabled] = next.btDhtEnabled
            p[Keys.btPexEnabled] = next.btPexEnabled
            p[Keys.btLpdEnabled] = next.btLpdEnabled
            p[Keys.btPort] = next.btPort.coerceIn(1024, 65535)
            p[Keys.btEncryption] = next.btEncryption
            p[Keys.searchEngine] = next.searchEngine
            p[Keys.browserIncognito] = next.browserIncognito
            p[Keys.browserUserAgent] = next.browserUserAgent
            p[Keys.browserBlockTrackers] = next.browserBlockTrackers
            p[Keys.browserConfirmDownload] = next.browserConfirmDownload
            p[Keys.browserCustomHome] = next.browserCustomHome
            p[Keys.notifyEnabled] = next.notifyEnabled
            p[Keys.backgroundKeepAlive] = next.backgroundKeepAlive
            p[Keys.pauseOnLowBattery] = next.pauseOnLowBattery
            p[Keys.seedOnlyChargingWifi] = next.seedOnlyChargingWifi
            p[Keys.theme] = next.theme
            p[Keys.dynamicColor] = next.dynamicColor
            p[Keys.fontScale] = next.fontScale.coerceIn(0.8f, 1.5f)
            p[Keys.language] = next.language
            p[Keys.disabledBuiltinSources] = next.disabledBuiltinSources
            p[Keys.searchSourceCatalogUrl] = next.searchSourceCatalogUrl
            p[Keys.apiConfigsJson] = next.apiConfigsJson
            p[Keys.imageUploadConsent] = next.imageUploadConsent
            p[Keys.imageCacheAutoDeleteDays] = next.imageCacheAutoDeleteDays
            p[Keys.remoteImageSearchUrl] = next.remoteImageSearchUrl
            p[Keys.trackerBlocklistEnabled] = next.trackerBlocklistEnabled
            p[Keys.onboardingDone] = next.onboardingDone
            p[Keys.privacyAccepted] = next.privacyAccepted
            p[Keys.playerAutoPlay] = next.playerAutoPlay
            p[Keys.subtitleSize] = next.subtitleSize
            p[Keys.subtitlePosition] = next.subtitlePosition
            p[Keys.subtitleColor] = next.subtitleColor
            p[Keys.subtitleSearchUrl] = next.subtitleSearchUrl
            p[Keys.recordDurationLimitSec] = next.recordDurationLimitSec
            p[Keys.proxyEnabled] = next.proxyEnabled
            p[Keys.proxyType] = next.proxyType
            p[Keys.proxyHost] = next.proxyHost
            p[Keys.proxyPort] = next.proxyPort
            p[Keys.proxyUser] = next.proxyUser
            p[Keys.proxyPass] = next.proxyPass
        }
    }

    suspend fun setBuiltinSourceEnabled(id: String, enabled: Boolean) {
        update { s ->
            s.copy(disabledBuiltinSources = if (enabled) s.disabledBuiltinSources - id else s.disabledBuiltinSources + id)
        }
    }

    suspend fun setBuiltinSourcesEnabled(ids: Set<String>, enabled: Boolean) {
        update { s ->
            s.copy(disabledBuiltinSources = if (enabled) s.disabledBuiltinSources - ids else s.disabledBuiltinSources + ids)
        }
    }

    suspend fun snapshot(): AppSettings = settingsSnapshot()
    private suspend fun settingsSnapshot(): AppSettings = settings.first()

    fun proxyConfig(s: AppSettings): ProxyConfig = ProxyConfig(
        enabled = s.proxyEnabled, type = s.proxyType, host = s.proxyHost,
        port = s.proxyPort, username = s.proxyUser, password = s.proxyPass
    )
}
