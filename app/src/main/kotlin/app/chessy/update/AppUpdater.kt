package app.chessy.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.provider.Settings
import android.util.Log
import app.chessy.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

/**
 * 在线更新（和 Fold DS、书边译同一个更新站 update.lemonation.cloud）。
 *
 * 发布端：tools/publish_update.sh。清单 latest.json 里除了完整 APK，还列出从前几个版本到这个版本的
 * 增量包（tools/apkdelta.py）。已安装的版本有对应增量包时只下增量包（通常 1～3MB），用已安装的
 * APK（applicationInfo.sourceDir）拼出新 APK；拼出来 SHA-256 对不上、或没有增量包时下完整 APK。
 * 新 APK 直接写进系统安装会话，不在手机上另存一份 240MB 的文件。
 *
 * 更新地址带一段随机目录（local.properties 的 update.secret），因为 APK 里有网关 Key，
 * 不能放在谁都猜得到的地址上。没配时更新功能不可用。
 */
class AppUpdater(private val context: Context) {

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        data class Available(val manifest: Manifest, val downloadBytes: Long, val delta: Boolean) : State
        data class Downloading(val done: Long, val total: Long, val delta: Boolean) : State
        /** 已交给系统安装界面，等用户确认。 */
        data object Installing : State
        data class Failed(val message: String) : State
    }

    @Serializable
    data class Manifest(
        val version: String,
        val versionCode: Long,
        val apkUrl: String,
        val size: Long,
        val sha256: String,
        val notes: String = "",
        val publishedAt: String = "",
        val deltas: List<Delta> = emptyList(),
    )

    @Serializable
    data class Delta(val fromVersionCode: Long, val url: String, val size: Long, val sha256: String)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state
    private var job: Job? = null

    val configured: Boolean get() = BuildConfig.UPDATE_PATH.isNotEmpty()

    /** [quiet] = 启动时的自动检查：失败和"已是最新"都不显示。 */
    fun check(quiet: Boolean = false) {
        if (!configured || job?.isActive == true) return
        val s = _state.value
        if (s is State.Downloading || s is State.Installing) return
        job = scope.launch {
            if (!quiet) _state.value = State.Checking
            _state.value = try {
                val m = fetchManifest()
                if (m.versionCode <= BuildConfig.VERSION_CODE) {
                    if (quiet) State.Idle else State.UpToDate
                } else {
                    val d = deltaFor(m)
                    State.Available(m, d?.size ?: m.size, d != null)
                }
            } catch (e: Exception) {
                Log.w(TAG, "check failed", e)
                if (quiet) State.Idle else State.Failed("检查更新失败：${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    fun download() {
        val m = (_state.value as? State.Available)?.manifest ?: return
        if (job?.isActive == true) return
        if (!context.packageManager.canRequestPackageInstalls()) {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            _state.value = State.Failed("请先允许 Chessy「安装未知应用」，回来再点一次更新")
            return
        }
        job = scope.launch {
            _state.value = try {
                val d = deltaFor(m)
                val ok = d != null && runCatching { installViaDelta(m, d) }
                    .onFailure { Log.w(TAG, "delta update failed, falling back to full APK", it) }
                    .getOrDefault(false)
                if (!ok) installFull(m)
                State.Installing
            } catch (e: Exception) {
                Log.w(TAG, "update failed", e)
                State.Failed("更新失败：${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    /** 安装结果回调（[UpdateReceiver]）。 */
    internal fun onInstallFinished(ok: Boolean, message: String?) {
        if (!ok) _state.value = State.Failed("安装没完成${message?.let { "：$it" } ?: ""}")
    }

    // ---------- 内部 ----------

    private fun deltaFor(m: Manifest): Delta? =
        m.deltas.firstOrNull { it.fromVersionCode == BuildConfig.VERSION_CODE.toLong() }

    private fun fetchManifest(): Manifest {
        val body = open(CHANNEL_URL + "latest.json").use { it.readBytes().toString(Charsets.UTF_8) }
        val m = JSON.decodeFromString(Manifest.serializer(), body)
        if (m.sha256.length != 64 || m.size <= 0) throw IOException("更新清单格式不对")
        trusted(m.apkUrl); m.deltas.forEach { trusted(it.url) }
        return m
    }

    /** 增量：下增量包（小，先存 cache 校验）→ 用已安装 APK 拼出新 APK 写进安装会话。拼错返回 false。 */
    private fun installViaDelta(m: Manifest, d: Delta): Boolean {
        val dir = File(context.cacheDir, "update").apply { mkdirs() }
        val patch = File(dir, "v${m.versionCode}.delta")
        try {
            val md = MessageDigest.getInstance("SHA-256")
            open(d.url).use { inp ->
                patch.outputStream().use { out ->
                    copy(inp, out, md) { done -> _state.value = State.Downloading(done, d.size, delta = true) }
                }
            }
            if (!hex(md.digest()).equals(d.sha256, ignoreCase = true)) throw IOException("增量包校验失败")
            return writeSession(m) { out, digest ->
                RandomAccessFile(context.applicationInfo.sourceDir, "r").use { base ->
                    GZIPInputStream(patch.inputStream().buffered(), 64 * 1024).use { p ->
                        ApkDelta.apply(p, base, DigestOut(out, digest))
                    }
                }
            }
        } finally {
            patch.delete()
        }
    }

    private fun installFull(m: Manifest) {
        val ok = writeSession(m) { out, digest ->
            open(m.apkUrl).use { inp ->
                copy(inp, out, digest) { done -> _state.value = State.Downloading(done, m.size, delta = false) }
            }
        }
        if (!ok) throw IOException("下载的安装包校验失败")
    }

    /** 开一个安装会话，[write] 往里写 APK；大小和 SHA-256 都对才提交，否则放弃会话返回 false。 */
    private fun writeSession(m: Manifest, write: (OutputStream, MessageDigest) -> Unit): Boolean {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(m.size)
        }
        val id = installer.createSession(params)
        val session = installer.openSession(id)
        try {
            val md = MessageDigest.getInstance("SHA-256")
            var written = 0L
            session.openWrite("base.apk", 0, m.size).use { raw ->
                val counting = object : OutputStream() {
                    override fun write(b: Int) { raw.write(b); written++ }
                    override fun write(b: ByteArray, off: Int, len: Int) { raw.write(b, off, len); written += len }
                }
                write(counting, md)
                counting.flush()
                session.fsync(raw)
            }
            if (written != m.size || !hex(md.digest()).equals(m.sha256, ignoreCase = true)) {
                session.abandon()
                return false
            }
            val pi = PendingIntent.getBroadcast(
                context, id, Intent(context, UpdateReceiver::class.java).setPackage(context.packageName),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            session.commit(pi.intentSender)
            return true
        } catch (e: Exception) {
            runCatching { session.abandon() }
            throw e
        } finally {
            session.close()
        }
    }

    private class DigestOut(private val out: OutputStream, private val md: MessageDigest) : OutputStream() {
        override fun write(b: Int) { out.write(b); md.update(b.toByte()) }
        override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); md.update(b, off, len) }
    }

    private fun copy(inp: InputStream, out: OutputStream, md: MessageDigest, progress: (Long) -> Unit) {
        val buf = ByteArray(64 * 1024)
        var done = 0L
        var lastReport = 0L
        while (true) {
            val n = inp.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            md.update(buf, 0, n)
            done += n
            if (done - lastReport >= 256 * 1024) { progress(done); lastReport = done }
        }
        progress(done)
    }

    private fun open(url: String): InputStream {
        val c = URL(trusted(url)).openConnection() as HttpURLConnection
        c.connectTimeout = 20_000
        c.readTimeout = 30_000
        c.instanceFollowRedirects = false
        c.setRequestProperty("Accept-Encoding", "identity")
        val code = c.responseCode
        if (code !in 200..299) { c.disconnect(); throw IOException("服务器返回 $code") }
        return c.inputStream.buffered(64 * 1024)
    }

    private fun trusted(url: String): String {
        if (!url.startsWith(CHANNEL_URL)) throw IOException("更新地址不受信任")
        return url
    }

    companion object {
        private const val TAG = "ChessyUpdate"
        private val JSON = Json { ignoreUnknownKeys = true }
        val CHANNEL_URL = "https://update.lemonation.cloud/chessy/${BuildConfig.UPDATE_PATH}/"

        private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    }
}
