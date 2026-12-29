package com.fetch.core.data

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.IntentCompat
import com.fetch.core.datastore.SettingsStore
import com.fetch.core.model.Release
import com.fetch.core.model.UpdateState
import com.fetch.core.protocol.Releases
import com.fetch.core.protocol.Versions
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * New versions, straight from the project's releases on GitHub. They are loaded quietly, and only one that lies here
 * complete is worth a question. A file counts only when it hashes to what GitHub says, is this very app, is newer,
 * and is signed with the key this copy is signed with.
 */
@Singleton
class UpdateRepository @Inject constructor(@ApplicationContext private val context: Context, private val settings: SettingsStore) {
    private val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val folder get() = File(context.cacheDir, "updates")
    private val one = Mutex()
    /** Work goes on when the screen that asked for it is gone. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Current(prefs.getLong(CHECKED, 0)))
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    /** When somebody last said "Next time". */
    private val since = MutableStateFlow(prefs.getLong(SINCE, 0))

    /** What the screens show, see [shownUpdate]. */
    val shown: Flow<UpdateState?> = shownUpdate(state, since, settings.settings.map { it.updateAgain })

    /** Where to ask and where files may come from. Only trial builds ever change these. */
    var feed = Releases.FEED
    var home = Releases.HOME

    val installed: String by lazy { runCatching { own().versionName }.getOrNull() ?: "0" }

    /** "Next time": asks again after the time chosen in the settings. */
    fun askLater() {
        quietFromNow()
        (_state.value as? UpdateState.Failed)?.release?.let { _state.value = UpdateState.Ready(it) }
    }

    private fun quietFromNow() { val at = System.currentTimeMillis(); prefs.edit().putLong(SINCE, at).apply(); since.value = at }

    /** True once for every time there is something to ask: a notification stays until it is answered. */
    fun untold(r: Release): Boolean = prefs.getString(TOLD, null) != "${r.version} ${since.value}"
    fun told(r: Release) = prefs.edit().putString(TOLD, "${r.version} ${since.value}").apply()

    /**
     * Asks GitHub and loads what is newer, without showing it. [now] is somebody asking. By itself only when allowed,
     * and not sooner than [atLeast] after the last answer. Comes back when all of it is done.
     */
    suspend fun check(now: Boolean, atLeast: Long = Releases.IN_BACKGROUND) {
        if (!now && !settings.current().checkUpdates) return
        scope.launch {
            if (!one.tryLock()) return@launch
            try {
                // Android may be asking about an install right now; that comes first.
                if (_state.value is UpdateState.Installing) return@launch
                val found = if (now || Releases.due(prefs.getLong(CHECKED, 0), System.currentTimeMillis(), atLeast)) look(now) else known()
                if (found != null) load(found, now)
            } finally { one.unlock() }
        }.join()
    }

    /** What an earlier look found still stands after a restart. */
    private fun known(): Release? = prefs.getString(FOUND, null)?.let { runCatching { Releases.newer(it, installed, home) }.getOrNull() }

    /** While nothing has changed GitHub answers with an empty page. */
    private fun look(now: Boolean): Release? {
        val before = _state.value
        try {
            if (now) _state.value = UpdateState.Checking
            // The mark counts only for the version that got it: another one may read the same answer differently.
            val mark = prefs.getString(MARK, null)?.takeIf { it.startsWith("$installed ") }?.substringAfter(' ')
            var fresh = mark
            // Nothing about this phone or its owner goes along, just the question.
            val text = http.newCall(Request.Builder().url(feed).header("Accept", "application/vnd.github+json").header("User-Agent", "Fetch").apply { if (mark != null) header("If-None-Match", mark) }.build()).execute().use { r ->
                if (r.code == 304 && mark != null) return@use null
                fresh = r.header("ETag")
                if (!r.isSuccessful) throw IOException(if (r.code == 403 || r.code == 429) "GitHub is busy, try again in an hour" else "GitHub answered ${r.code}")
                r.body?.source()?.let { s -> s.request(MAX_ANSWER + 1); if (s.buffer.size > MAX_ANSWER) throw IOException("The answer is too long"); s.readUtf8() }.orEmpty()
            }
            // Nothing new since the last look: what it found, if anything, still stands.
            val answer = text ?: prefs.getString(FOUND, null)
            val found = answer?.let { Releases.newer(it, installed, home) }
            val at = System.currentTimeMillis()
            prefs.edit().putLong(CHECKED, at).putString(FOUND, answer.takeIf { found != null }).putString(MARK, fresh?.let { "$installed $it" }).apply()
            if (found == null) { folder.deleteRecursively(); _state.value = UpdateState.Current(at) }
            return found
        } catch (e: Exception) {
            // A failed look in the background is nobody's business; the next opening or hour tries again.
            _state.value = if (now) UpdateState.Failed(plain(e, "Couldn't ask GitHub"), null) else before
            // What an earlier look found can still be loaded.
            return if (now) null else known()
        }
    }

    /** Makes sure that [r] lies here complete and checked. */
    private fun load(r: Release, now: Boolean): File? {
        val file = File(folder.apply { mkdirs() }, "fetch-${r.sha256.take(16)}.apk")
        val before = _state.value
        // A look nobody asked for doesn't wipe away why the last try to install failed.
        if (file.length() == r.size && (before is UpdateState.Ready && before.release == r || before is UpdateState.Failed && !before.silent && before.release == r)) return file
        // A file that was thrown away isn't loaded over and over.
        if (!now && prefs.getString(REFUSED, null) == r.sha256) { _state.value = UpdateState.Failed("The newer version can't be used", r, silent = true); return null }
        return try {
            if (!(file.length() == r.size && hash(file) == r.sha256)) download(r, file)
            try { verify(file) } catch (e: Exception) { file.delete(); throw e }
            _state.value = UpdateState.Ready(r)
            file
        } catch (e: Exception) {
            if (e is SecurityException) prefs.edit().putString(REFUSED, r.sha256).apply()
            _state.value = UpdateState.Failed(plain(e, "The download stopped"), r, silent = true)
            null
        }
    }

    /** Hands the version that lies here to Android, which answers [InstallReceiver]. */
    fun install() = scope.launch {
        one.withLock {
            if (_state.value is UpdateState.Installing) return@launch
            val r = known() ?: return@launch
            // The phone may have cleared away the file in the meantime. Then it is loaded again first.
            val file = load(r, now = true) ?: return@launch
            try {
                if (hash(file) != r.sha256) { file.delete(); throw SecurityException("The file has changed, so it was thrown away") }
                verify(file)
                _state.value = UpdateState.Installing(r)
                hand(file)
            } catch (e: Exception) { _state.value = UpdateState.Failed(plain(e, "It couldn't be installed"), r) }
        }
    }

    /** Android's own question, whether to install. It doesn't open while Fetch is out of sight, so it can be asked again. */
    internal var question: Intent? = null

    fun ask() {
        val now = _state.value as? UpdateState.Installing ?: return
        val q = question ?: return stopped("Android didn't say how to go on")
        _state.value = now.copy(asks = true)
        runCatching { context.startActivity(q.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { stopped("Android didn't open its question") }
    }

    /** Android didn't go through with it. [why] is null when the person said no. */
    fun stopped(why: String?) {
        val r = (_state.value as? UpdateState.Installing)?.release ?: return
        if (why == null) quietFromNow()
        _state.value = if (why == null) UpdateState.Ready(r) else UpdateState.Failed(why, r)
    }

    /** Goes on where an earlier try stopped. */
    private fun download(r: Release, to: File) {
        val part = File(folder, "part-${r.sha256.take(16)}")
        folder.listFiles()?.filter { it != part }?.forEach { it.delete() }
        if (part.length() >= r.size) part.delete()
        var done = part.length()
        _state.value = UpdateState.Loading(r, done / r.size.toFloat())
        val sum = MessageDigest.getInstance("SHA-256")
        http.newCall(Request.Builder().url(r.url).header("User-Agent", "Fetch").apply { if (done > 0) header("Range", "bytes=$done-") }.build()).execute().use { answer ->
            if (!answer.isSuccessful) { if (answer.code == 416) part.delete(); throw IOException("GitHub answered ${answer.code}") }
            val from = answer.body?.byteStream() ?: throw IOException("The file is empty")
            if (answer.code == 206 && answer.header("Content-Range")?.startsWith("bytes $done-") == true) feed(part, sum) else done = 0
            FileOutputStream(part, done > 0).use { out ->
                val b = ByteArray(64 * 1024)
                var shown = done
                while (true) {
                    val n = from.read(b)
                    if (n < 0) break
                    done += n
                    if (done > r.size) { part.delete(); throw SecurityException("The file is longer than announced, so it was thrown away") }
                    out.write(b, 0, n); sum.update(b, 0, n)
                    if (done - shown > minOf(r.size / 100, STEP)) { shown = done; _state.value = UpdateState.Loading(r, done / r.size.toFloat()) }
                }
                if (done < r.size) throw IOException("The download stopped too early")
            }
        }
        if (hex(sum.digest()) != r.sha256) { part.delete(); throw SecurityException("The file isn't the one GitHub announced, so it was thrown away") }
        if (!part.renameTo(to)) throw IOException("There is no room for the file")
    }

    private fun hash(f: File): String = MessageDigest.getInstance("SHA-256").also { feed(f, it) }.let { hex(it.digest()) }

    private fun feed(f: File, sum: MessageDigest) = f.inputStream().use { s -> val b = ByteArray(64 * 1024); while (true) { val n = s.read(b); if (n < 0) break; sum.update(b, 0, n) } }

    private fun verify(file: File) {
        val new = context.packageManager.getPackageArchiveInfo(file.path, flags) ?: throw SecurityException("The file isn't an app")
        val old = own()
        if (new.packageName != context.packageName) throw SecurityException("The file is another app, so it was thrown away")
        if (code(new) <= code(old) || !Versions.newer(new.versionName.orEmpty(), old.versionName.orEmpty())) throw SecurityException("The file isn't newer than what you have")
        val signers = signers(new)
        if (signers.isEmpty() || signers != signers(old)) throw SecurityException("The file is signed by somebody else, so it was thrown away")
    }

    // Before Android 9 there is only the old way to ask, and Android 9 answers about files only when asked both ways.
    @Suppress("DEPRECATION")
    private val flags = PackageManager.GET_SIGNATURES or (if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else 0)

    private fun own(): PackageInfo = context.packageManager.getPackageInfo(context.packageName, flags)

    @Suppress("DEPRECATION")
    private fun code(p: PackageInfo) = if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else p.versionCode.toLong()

    @Suppress("DEPRECATION")
    @SuppressLint("PackageManagerGetSignatures")
    private fun signers(p: PackageInfo): Set<String> {
        val all = (if (Build.VERSION.SDK_INT >= 28) p.signingInfo?.apkContentsSigners else null) ?: p.signatures
        return all.orEmpty().map { hex(MessageDigest.getInstance("SHA-256").digest(it.toByteArray())) }.toSet()
    }

    private fun hand(file: File) {
        val installer = context.packageManager.packageInstaller
        installer.mySessions.forEach { s -> runCatching { installer.abandonSession(s.sessionId) } }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(file.length())
            // Once Fetch has installed itself before, newer phones needn't ask again.
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { s ->
            s.openWrite("fetch.apk", 0, file.length()).use { out -> file.inputStream().use { it.copyTo(out) }; s.fsync(out) }
            val back = Intent(context, InstallReceiver::class.java).setPackage(context.packageName)
            // Android adds its answer to this one, so it can't be sealed.
            val pending = PendingIntent.getBroadcast(context, id, back, PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0))
            s.commit(pending.intentSender)
        }
    }

    private fun plain(e: Exception, otherwise: String): String = when (e) {
        is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketTimeoutException -> "GitHub can't be reached"
        is IOException, is SecurityException -> e.message ?: otherwise
        else -> otherwise
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    private companion object {
        const val MAX_ANSWER = 1024L * 1024
        const val STEP = 256L * 1024
        const val CHECKED = "checked"
        const val SINCE = "since"
        const val REFUSED = "refused"
        const val FOUND = "found"
        const val TOLD = "told"
        const val MARK = "mark"
    }
}

/** Android's answer about a new version we asked it to install. */
@AndroidEntryPoint
class InstallReceiver : BroadcastReceiver() {
    @Inject lateinit var updates: UpdateRepository

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                updates.question = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                updates.ask()
            }
            // This copy is about to be replaced.
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_FAILURE_ABORTED -> updates.stopped(null)
            PackageInstaller.STATUS_FAILURE_STORAGE -> updates.stopped("There isn't enough room on the phone")
            PackageInstaller.STATUS_FAILURE_BLOCKED -> updates.stopped("The phone blocks installing it")
            else -> updates.stopped("Android refused to install it")
        }
    }
}
