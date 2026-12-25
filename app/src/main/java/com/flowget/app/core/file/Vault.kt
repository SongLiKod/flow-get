package com.flowget.app.core.file

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.flowget.app.core.common.ErrorCode
import com.flowget.app.core.common.FLog
import com.flowget.app.core.common.FlowResult
import com.flowget.app.core.common.IdGenerator
import com.flowget.app.core.media.MediaCategory
import com.flowget.app.core.media.MediaThumbnail
import com.flowget.app.core.media.MediaTypeResolver
import com.flowget.app.data.db.AppDatabase
import com.flowget.app.data.db.VaultEntryEntity
import com.flowget.app.data.db.VaultMigrationEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** 私密空间验证：PBKDF2 密码派生 + 生物识别（BiometricPrompt）/ 锁屏凭据兜底，失败锁定策略。 */
class VaultAuth(context: Context) {
    private val prefs = context.getSharedPreferences("flowget_vault_auth", Context.MODE_PRIVATE)
    private var failedAttempts = 0
    private var lockedUntil = 0L

    fun hasPassword(): Boolean = prefs.contains(KEY_SALT) && prefs.contains(KEY_HASH)

    fun setPassword(password: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val hash = derive(password, salt, ITERATIONS)
        prefs.edit()
            .putString(KEY_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString(KEY_HASH, Base64.encodeToString(hash, Base64.NO_WRAP))
            .putInt(KEY_ITERATIONS, ITERATIONS)
            .apply()
        failedAttempts = 0
    }

    fun clearPassword() {
        prefs.edit().clear().apply()
        failedAttempts = 0
    }

    fun isLockedOut(): Boolean = System.currentTimeMillis() < lockedUntil
    fun lockoutRemainingSec(): Int = ((lockedUntil - System.currentTimeMillis()) / 1000).coerceAtLeast(0).toInt()

    fun verifyPassword(password: String): Boolean {
        if (isLockedOut()) return false
        if (!hasPassword()) return false
        val salt = try { Base64.decode(prefs.getString(KEY_SALT, ""), Base64.NO_WRAP) } catch (_: Throwable) { return false }
        val expected = try { Base64.decode(prefs.getString(KEY_HASH, ""), Base64.NO_WRAP) } catch (_: Throwable) { return false }
        val iterations = prefs.getInt(KEY_ITERATIONS, ITERATIONS).coerceAtLeast(10_000)
        val actual = derive(password, salt, iterations)
        val ok = MessageDigest.isEqual(expected, actual)
        if (ok) {
            failedAttempts = 0
        } else {
            failedAttempts++
            if (failedAttempts >= 5) {
                val lockSec = when {
                    failedAttempts >= 10 -> 300
                    failedAttempts >= 7 -> 60
                    else -> 30
                }
                lockedUntil = System.currentTimeMillis() + lockSec * 1000L
            }
        }
        return ok
    }

    fun failedAttemptCount(): Int = failedAttempts

    /** 生物识别可用性（API 28+）。 */
    fun biometricAvailable(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return (context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isDeviceSecure == true
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bm = context.getSystemService(Context.BIOMETRIC_SERVICE) as? BiometricManager
                bm?.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS
            } else {
                (context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isDeviceSecure == true
            }
        } catch (_: Throwable) { false }
    }

    /** API 28+ 生物识别；成功回调 true。API 26-27 或不可用时返回 false，UI 可改用锁屏确认或密码。 */
    fun authenticateBiometric(activity: Activity, title: String = "验证身份进入私密空间", onResult: (Boolean) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) { onResult(false); return }
        try {
            val executor = Executor { it.run() }
            val prompt = BiometricPrompt.Builder(activity)
                .setTitle(title)
                .setSubtitle("使用指纹/面容验证")
                .setNegativeButton("取消", executor) { _, _ -> onResult(false) }
                .build()
            prompt.authenticate(CancellationSignal(), executor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) { onResult(true) }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) { onResult(false) }
                override fun onAuthenticationFailed() { }
            })
        } catch (t: Throwable) {
            FLog.w("VAULT", "biometric failed: ${t.message}")
            onResult(false)
        }
    }

    fun confirmCredentialIntent(context: Context): Intent? {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return null
        if (!km.isDeviceSecure) return null
        return km.createConfirmDeviceCredentialIntent("验证身份", "请验证设备锁屏密码以进入私密空间")
    }

    private fun derive(password: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    companion object {
        private const val KEY_SALT = "salt"
        private const val KEY_HASH = "hash"
        private const val KEY_ITERATIONS = "iterations"
        private const val ITERATIONS = 120_000
    }
}

data class VaultProgress(val doneBytes: Long, val totalBytes: Long)

/** 私密空间容器：独立目录 + .nomedia + AES-256-GCM 分块加密（4MB），密钥由 Android Keystore 主密钥包裹。 */
class VaultStore(private val context: Context, private val db: AppDatabase) {
    private val vaultDir = File(context.filesDir, "vault").apply { mkdirs() }
    private val encDir = File(vaultDir, "enc").apply { mkdirs() }
    private val tmpDir = File(vaultDir, "tmp").apply { mkdirs() }
    private val thumbDir = File(vaultDir, "thumbs").apply { mkdirs() }
    private val keyWrapFile = File(vaultDir, "key.wrap")
    private val dataKey: ByteArray by lazy { getOrCreateDataKey() }
    private val unlocked = AtomicBoolean(false)
    private val thumbnailSemaphore = Semaphore(2)
    val auth = VaultAuth(context)

    init {
        try {
            File(vaultDir, ".nomedia").writeText("")
            File(encDir, ".nomedia").writeText("")
            File(tmpDir, ".nomedia").writeText("")
            File(thumbDir, ".nomedia").writeText("")
        } catch (_: Throwable) { }
    }

    fun isUnlocked(): Boolean = unlocked.get()
    fun unlockWithPassword(password: String): Boolean {
        if (auth.hasPassword() && auth.verifyPassword(password)) { unlocked.set(true); return true }
        return false
    }
    fun unlockAfterBiometric(verified: Boolean): Boolean {
        if (verified) { unlocked.set(true); return true }
        return false
    }
    fun lock() {
        unlocked.set(false)
        MediaThumbnail.clearMemory()
    }

    /** 首次设置密码（或重置），同时生成数据密钥。 */
    fun setupPassword(password: String) {
        auth.setPassword(password)
        getOrCreateDataKey()
        unlocked.set(true)
    }

    suspend fun moveIn(source: File, onProgress: suspend (VaultProgress) -> Unit = {}): FlowResult<VaultEntryEntity> = withContext(Dispatchers.IO) {
        if (!source.exists() || !source.isFile) return@withContext FlowResult.Failure(ErrorCode.FM_VAULT_AUTH, "源文件不存在")
        if (!unlocked.get()) return@withContext FlowResult.Failure(ErrorCode.FM_VAULT_LOCKED)
        val id = IdGenerator.newId()
        val encName = "$id.bin"
        val tmp = File(encDir, "$encName.tmp")
        val finalEnc = File(encDir, encName)
        try {
            db.vaultDao().upsertMigration(VaultMigrationEntity(id, id, source.absolutePath, "ENCRYPTING", source.length(), 0))
            val key = SecretKeySpec(dataKey, "AES")
            val rand = SecureRandom()
            var written = 0L
            source.inputStream().use { input ->
                tmp.outputStream().buffered(256 * 1024).use { out ->
                    val buf = ByteArray(4 * 1024 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        val iv = ByteArray(12).also { rand.nextBytes(it) }
                        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
                        val encrypted = cipher.doFinal(buf, 0, n)
                        out.write(iv.size)
                        out.write(iv.size shr 8)
                        out.write(iv.size shr 16)
                        out.write(iv.size shr 24)
                        out.write(iv)
                        out.write(encrypted)
                        written += n
                        db.vaultDao().upsertMigration(VaultMigrationEntity(id, id, source.absolutePath, "ENCRYPTING", source.length(), written))
                        onProgress(VaultProgress(written, source.length()))
                    }
                }
            }
            if (finalEnc.exists()) finalEnc.delete()
            if (!tmp.renameTo(finalEnc)) { tmp.copyTo(finalEnc, overwrite = true); tmp.delete() }
            val entry = VaultEntryEntity(
                id = id, encName = encName, origName = source.name, size = source.length(),
                addedAt = System.currentTimeMillis(), mimeType = FileOpener.mimeFromName(source.name), chunkSize = 4 * 1024 * 1024
            )
            db.vaultDao().insertEntry(entry)
            db.vaultDao().deleteMigration(id)
            try { source.delete() } catch (_: Throwable) { }
            FlowResult.Success(entry)
        } catch (e: Exception) {
            FLog.e("VAULT", "moveIn failed: ${e.message}")
            try { tmp.delete() } catch (_: Throwable) { }
            try { finalEnc.delete() } catch (_: Throwable) { }
            try { db.vaultDao().deleteMigration(id) } catch (_: Throwable) { }
            FlowResult.Failure(ErrorCode.FM_IO_ERROR, e.message)
        }
    }

    suspend fun moveOut(entry: VaultEntryEntity, destDir: File, onProgress: suspend (VaultProgress) -> Unit = {}): FlowResult<File> = withContext(Dispatchers.IO) {
        if (!unlocked.get()) return@withContext FlowResult.Failure(ErrorCode.FM_VAULT_LOCKED)
        val src = File(encDir, entry.encName)
        if (!src.exists()) return@withContext FlowResult.Failure(ErrorCode.FM_IO_ERROR, "加密文件丢失")
        if (!destDir.exists()) destDir.mkdirs()
        val dest = uniqueFile(destDir, entry.origName)
        val tmp = File(destDir, "${dest.name}.decrypt.tmp")
        try {
            db.vaultDao().upsertMigration(VaultMigrationEntity("out_${entry.id}", entry.id, dest.absolutePath, "DECRYPTING", entry.size, 0))
            decryptFile(src, tmp, entry, onProgress)
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) { tmp.copyTo(dest, overwrite = true); tmp.delete() }
            src.delete()
            try { File(thumbDir, "${entry.id}.bin").delete() } catch (_: Throwable) { }
            db.vaultDao().deleteEntry(entry.id)
            db.vaultDao().deleteMigration("out_${entry.id}")
            FlowResult.Success(dest)
        } catch (e: Exception) {
            FLog.e("VAULT", "moveOut failed: ${e.message}")
            try { tmp.delete() } catch (_: Throwable) { }
            try { db.vaultDao().deleteMigration("out_${entry.id}") } catch (_: Throwable) { }
            FlowResult.Failure(ErrorCode.FM_IO_ERROR, e.message)
        }
    }

    /**
     * 私密空间列表缩略图：优先读取加密缩略图缓存；首次生成时临时解密到缓存取首帧/采样，
     * 生成后立即删除明文临时文件，并把缩略图用数据密钥加密保存到 vault/thumbs。
     */
    suspend fun loadThumbnail(entry: VaultEntryEntity): Bitmap? = withContext(Dispatchers.IO) {
        if (!unlocked.get()) return@withContext null
        val category = MediaTypeResolver.resolve(File(entry.origName), entry.mimeType)
        val kind = when (category) {
            MediaCategory.VIDEO -> "VIDEO"
            MediaCategory.IMAGE -> "IMAGE"
            else -> return@withContext null
        }
        thumbnailSemaphore.withPermit {
            if (!unlocked.get()) return@withPermit null
            val thumbFile = File(thumbDir, "${entry.id}.bin")
            if (thumbFile.exists() && thumbFile.length() > 0) {
                try {
                    val plain = decryptBytes(thumbFile.readBytes())
                    if (plain != null) {
                        val cached = BitmapFactory.decodeByteArray(plain, 0, plain.size)
                        if (cached != null) return@withPermit cached
                    }
                } catch (_: Throwable) { }
                try { thumbFile.delete() } catch (_: Throwable) { }
            }
            val src = File(encDir, entry.encName)
            if (!src.exists()) return@withPermit null
            val tmpDir = File(context.cacheDir, "vault_thumb_tmp").apply { mkdirs() }
            try { File(tmpDir, ".nomedia").writeText("") } catch (_: Throwable) { }
            val ext = entry.origName.substringAfterLast('.', if (kind == "VIDEO") "mp4" else "jpg").take(8)
            val tmp = File(tmpDir, "${entry.id}.$ext")
            try {
                decryptFile(src, tmp, entry) { }
                val bitmap = MediaThumbnail.load(
                    context = context,
                    file = tmp,
                    kind = kind,
                    maxSizePx = 320,
                    useDiskCache = false,
                    cacheKeyOverride = "vault:${entry.id}:${entry.size}:${entry.addedAt}"
                ) ?: return@withPermit null
                try {
                    val out = ByteArrayOutputStream()
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
                    val encrypted = encryptBytes(out.toByteArray())
                    val thumbTmp = File(thumbDir, "${entry.id}.bin.tmp")
                    thumbTmp.writeBytes(encrypted)
                    if (thumbFile.exists()) thumbFile.delete()
                    if (!thumbTmp.renameTo(thumbFile)) {
                        thumbTmp.copyTo(thumbFile, overwrite = true)
                        thumbTmp.delete()
                    }
                } catch (_: Throwable) { }
                bitmap
            } catch (_: Throwable) {
                null
            } finally {
                try { tmp.delete() } catch (_: Throwable) { }
            }
        }
    }

    private fun encryptBytes(plain: ByteArray): ByteArray {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(dataKey, "AES"), GCMParameterSpec(128, iv))
        val encrypted = cipher.doFinal(plain)
        return ByteArray(1 + iv.size + encrypted.size).also { out ->
            out[0] = iv.size.toByte()
            System.arraycopy(iv, 0, out, 1, iv.size)
            System.arraycopy(encrypted, 0, out, 1 + iv.size, encrypted.size)
        }
    }

    private fun decryptBytes(blob: ByteArray): ByteArray? {
        if (blob.size <= 28) return null
        val ivLen = blob[0].toInt() and 0xFF
        if (ivLen <= 0 || ivLen > 64 || blob.size <= 1 + ivLen) return null
        val iv = blob.copyOfRange(1, 1 + ivLen)
        val cipherText = blob.copyOfRange(1 + ivLen, blob.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(dataKey, "AES"), GCMParameterSpec(128, iv))
        return cipher.doFinal(cipherText)
    }

    /** 解密到缓存临时文件用于播放/预览，调用方负责清理。 */
    suspend fun decryptToPreview(entry: VaultEntryEntity): FlowResult<File> = withContext(Dispatchers.IO) {
        if (!unlocked.get()) return@withContext FlowResult.Failure(ErrorCode.FM_VAULT_LOCKED)
        val src = File(encDir, entry.encName)
        if (!src.exists()) return@withContext FlowResult.Failure(ErrorCode.FM_IO_ERROR, "加密文件丢失")
        val previewDir = File(context.cacheDir, "vault_preview").apply { mkdirs() }
        try { File(previewDir, ".nomedia").writeText("") } catch (_: Throwable) { }
        val dest = uniqueFile(previewDir, entry.origName)
        try {
            decryptFile(src, dest, entry) { }
            FlowResult.Success(dest)
        } catch (e: Exception) {
            try { dest.delete() } catch (_: Throwable) { }
            FlowResult.Failure(ErrorCode.FM_IO_ERROR, e.message)
        }
    }

    private suspend fun decryptFile(src: File, dest: File, entry: VaultEntryEntity, onProgress: suspend (VaultProgress) -> Unit) {
        val key = SecretKeySpec(dataKey, "AES")
        val totalPlain = entry.size
        var writtenPlain = 0L
        src.inputStream().buffered(256 * 1024).use { input ->
            dest.outputStream().buffered(256 * 1024).use { out ->
                val header = ByteArray(4)
                while (writtenPlain < totalPlain) {
                    if (!readFully(input, header, 4)) break
                    val ivLen = (header[0].toInt() and 0xFF) or ((header[1].toInt() and 0xFF) shl 8) or
                        ((header[2].toInt() and 0xFF) shl 16) or ((header[3].toInt() and 0xFF) shl 24)
                    if (ivLen <= 0 || ivLen > 64) throw IllegalStateException("加密文件头损坏")
                    val iv = ByteArray(ivLen)
                    if (!readFully(input, iv, ivLen)) throw IllegalStateException("加密文件不完整")
                    val plainLen = minOf(entry.chunkSize.toLong(), totalPlain - writtenPlain).toInt()
                    val cipherLen = plainLen + 16
                    val cipherBytes = ByteArray(cipherLen)
                    if (!readFully(input, cipherBytes, cipherLen)) throw IllegalStateException("加密文件不完整")
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
                    val plain = cipher.doFinal(cipherBytes)
                    out.write(plain)
                    writtenPlain += plain.size
                    onProgress(VaultProgress(writtenPlain, totalPlain))
                }
            }
        }
        if (writtenPlain != totalPlain) throw IllegalStateException("解密长度不一致")
    }

    private fun readFully(input: java.io.InputStream, buf: ByteArray, len: Int): Boolean {
        var off = 0
        while (off < len) {
            val n = input.read(buf, off, len - off)
            if (n < 0) return false
            off += n
        }
        return true
    }

    suspend fun deleteEntry(entry: VaultEntryEntity): Boolean = withContext(Dispatchers.IO) {
        try {
            File(encDir, entry.encName).delete()
            try { File(thumbDir, "${entry.id}.bin").delete() } catch (_: Throwable) { }
            db.vaultDao().deleteEntry(entry.id)
            true
        } catch (_: Throwable) { false }
    }

    suspend fun recoverPending() = withContext(Dispatchers.IO) {
        try {
            tmpDir.listFiles()?.forEach { it.delete() }
            encDir.listFiles()?.filter { it.name.endsWith(".tmp") }?.forEach { it.delete() }
            db.vaultDao().getMigrations().forEach { m ->
                if (m.phase == "ENCRYPTING") {
                    // 若加密文件未完成：保留原文件，清理临时加密文件
                    val finalEnc = File(encDir, "${m.entryId}.bin")
                    if (!finalEnc.exists() && db.vaultDao().getEntry(m.entryId) == null) {
                        File(encDir, "${m.entryId}.bin.tmp").delete()
                    }
                    db.vaultDao().deleteMigration(m.id)
                } else if (m.phase == "DECRYPTING") {
                    try { File(m.origPath + ".decrypt.tmp").delete() } catch (_: Throwable) { }
                    db.vaultDao().deleteMigration(m.id)
                }
            }
        } catch (_: Throwable) { }
    }

    private fun uniqueFile(dir: File, name: String): File {
        val safe = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "vault_file" }
        var f = File(dir, safe)
        if (!f.exists()) return f
        val base = safe.substringBeforeLast('.')
        val ext = safe.substringAfterLast('.', "").let { if (it.isBlank()) "" else ".$it" }
        var i = 1
        while (f.exists()) { f = File(dir, "$base ($i)$ext"); i++ }
        return f
    }

    private fun getOrCreateDataKey(): ByteArray {
        val masterKey = getOrCreateMasterKey()
        if (keyWrapFile.exists()) {
            val blob = try { keyWrapFile.readBytes() } catch (t: Throwable) {
                throw IllegalStateException("读取私密空间密钥失败：${t.message ?: "IO 错误"}")
            }
            if (blob.size <= 28) throw IllegalStateException("私密空间密钥文件损坏")
            try {
                val ivLen = blob[0].toInt() and 0xFF
                if (ivLen <= 0 || ivLen > 64) throw IllegalStateException("密钥 IV 长度异常")
                val iv = blob.copyOfRange(1, 1 + ivLen)
                val cipherText = blob.copyOfRange(1 + ivLen, blob.size)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                // 解密允许传入 Keystore 加密时生成的 IV
                cipher.init(Cipher.DECRYPT_MODE, masterKey, GCMParameterSpec(128, iv))
                val key = cipher.doFinal(cipherText)
                if (key.size == 32) return key
                throw IllegalStateException("解包后的数据密钥长度异常")
            } catch (t: Throwable) {
                FLog.w("VAULT", "unwrap data key failed: ${t.message}")
                throw IllegalStateException("私密空间密钥校验失败，无法解密现有文件：${t.message ?: "密钥不匹配"}")
            }
        }
        val newKey = ByteArray(32).also { SecureRandom().nextBytes(it) }
        // Android Keystore 禁止调用方为加密指定 IV；由 Keystore 随机生成并通过 cipher.iv 读取
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, masterKey)
        val encrypted = cipher.doFinal(newKey)
        val iv = cipher.iv
        val blob = ByteArray(1 + iv.size + encrypted.size)
        blob[0] = iv.size.toByte()
        System.arraycopy(iv, 0, blob, 1, iv.size)
        System.arraycopy(encrypted, 0, blob, 1 + iv.size, encrypted.size)
        val wrapTmp = File(vaultDir, "key.wrap.tmp")
        try {
            wrapTmp.writeBytes(blob)
            if (!wrapTmp.renameTo(keyWrapFile)) {
                wrapTmp.copyTo(keyWrapFile, overwrite = true)
                wrapTmp.delete()
            }
        } catch (t: Throwable) {
            FLog.e("VAULT", "write key wrap failed", t)
            try { wrapTmp.delete() } catch (_: Throwable) { }
            throw IllegalStateException("保存私密空间主密钥失败：${t.message ?: "IO 错误"}")
        }
        return newKey
    }

    private fun getOrCreateMasterKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    companion object {
        private const val KEY_ALIAS = "flowget_vault_master_v1"
    }
}

/** 私密空间防泄露：FLAG_SECURE 可选、最近任务缩略图脱敏。 */
object VaultPrivacy {
    fun applySecureFlag(activity: Activity, enabled: Boolean) {
        try {
            if (enabled) activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            else activity.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        } catch (_: Throwable) { }
    }
}

/** 私密文件迁移中断恢复：启动时调用 recoverPending。 */
class VaultMigrator(private val vault: VaultStore) {
    suspend fun recover() = vault.recoverPending()
}
