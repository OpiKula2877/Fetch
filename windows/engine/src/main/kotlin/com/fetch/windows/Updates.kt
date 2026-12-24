package com.fetch.windows

import com.fetch.core.common.takePlaceOf
import com.fetch.core.crypto.Ed25519
import com.fetch.core.crypto.hexToBytes
import com.fetch.core.crypto.toHex
import com.fetch.core.model.Release
import com.fetch.core.model.UpdateState
import com.fetch.core.protocol.Releases
import com.fetch.core.protocol.Versions
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * New versions, straight from the project's releases on GitHub. Windows doesn't check who made an installer, so
 * Fetch does: it runs only one that hashes to what GitHub says and is signed, together with its version, by our key.
 */
object Updates {
    @Serializable
    private data class Kept(val checked: Long = 0, val later: String? = null, val announced: String? = null, val found: String? = null, val mark: String? = null)

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val http by lazy { OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build() }
    private val one = Mutex()
    private var file: File? = null
    private var kept = Kept()
    private var folder = File(System.getProperty("java.io.tmpdir"), "fetch-updates")

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Current(0))
    val state: StateFlow<UpdateState> = _state.asStateFlow()
    private val _later = MutableStateFlow<String?>(null)
    val later: StateFlow<String?> = _later.asStateFlow()

    /** Trials ask somewhere else. An installer still has to be signed with our key. */
    var feed = System.getProperty("fetch.releases")?.let { "$it/latest" } ?: Releases.FEED
    var home = System.getProperty("fetch.releases")?.let { "$it/" } ?: Releases.HOME
    /** Changed only by tests. */
    var key = "4239fd30dfd9e917ebd05ce9fa39df4b2314fa8247cd4f16ecab71c7c5383d06"
    var installed: String = Updates::class.java.getResource("/fetch-version.txt")?.readText()?.trim() ?: "0"
    var run: (File) -> Unit = ::replace
    /** Closes Fetch, so that the installer can do its work. */
    @Volatile var quit: () -> Unit = {}

    fun open(home: File) {
        folder = File(home, "updates")
        file = File(home, "updates.json").also { f -> kept = runCatching { json.decodeFromString(Kept.serializer(), f.readText()) }.getOrDefault(Kept()) }
        _later.value = kept.later
        _state.value = UpdateState.Current(kept.checked)
        // The installer that brought us here has done its work.
        runCatching { folder.listFiles()?.filter { it.name == "part" || it.name == "fetch-$installed.exe" }?.forEach { it.delete() } }
    }

    @Synchronized
    private fun keep(f: (Kept) -> Kept) {
        kept = f(kept)
        runCatching { file?.apply { parentFile.mkdirs() }?.writeText(json.encodeToString(Kept.serializer(), kept)) }
    }

    fun leaveForLater(version: String) { keep { it.copy(later = version) }; _later.value = version }
    fun unannounced(): Release? = (_state.value as? UpdateState.Ready)?.release?.takeIf { it.version != kept.later && it.version != kept.announced }
    fun announced(version: String) = keep { it.copy(announced = version) }

    /** As on the phone: asks not sooner than [atLeast] after the last answer, unless somebody wants to know [now]. */
    suspend fun check(now: Boolean, atLeast: Long) = withContext(Dispatchers.IO) {
        if (!now && !Releases.due(kept.checked, System.currentTimeMillis(), atLeast)) {
            val known = kept.found?.let { runCatching { Releases.newerForWindows(it, installed, home) }.getOrNull() }
            if (known != null && _state.value is UpdateState.Current) _state.value = UpdateState.Ready(known)
            return@withContext
        }
        if (!one.tryLock()) return@withContext
        val before = _state.value
        try {
            if (!now && before is UpdateState.Installing) return@withContext
            if (now) _state.value = UpdateState.Checking
            val mark = kept.mark?.takeIf { it.startsWith("$installed ") }?.substringAfter(' ')
            var fresh = mark
            // Nothing about this computer or its owner goes along, just the question.
            val text = http.newCall(request(feed).header("Accept", "application/vnd.github+json").apply { if (mark != null) header("If-None-Match", mark) }.build()).execute().use { r ->
                if (r.code == 304 && mark != null) return@use null
                fresh = r.header("ETag")
                if (!r.isSuccessful) throw IOException(if (r.code == 403 || r.code == 429) "GitHub is busy, try again in an hour" else "GitHub answered ${r.code}")
                r.body?.source()?.let { s -> s.request(MAX_ANSWER + 1); if (s.buffer.size > MAX_ANSWER) throw IOException("The answer is too long"); s.readUtf8() }.orEmpty()
            }
            val answer = text ?: kept.found
            val found = answer?.let { Releases.newerForWindows(it, installed, home) }
            val at = System.currentTimeMillis()
            keep { k -> k.copy(checked = at, found = answer.takeIf { found != null }, mark = fresh?.let { "$installed $it" }) }
            if (found == null) folder.deleteRecursively()
            _state.value = if (!now && found != null && (before as? UpdateState.Failed)?.release == found) before else found?.let { UpdateState.Ready(it) } ?: UpdateState.Current(at)
        } catch (e: Exception) {
            if (e is CancellationException) { _state.value = before; throw e }
            _state.value = if (now) UpdateState.Failed(plain(e, "Couldn't ask GitHub"), null) else before
        } finally { one.unlock() }
    }

    suspend fun install(r: Release) = withContext(Dispatchers.IO) {
        if (!one.tryLock()) return@withContext
        try {
            if (!Versions.newer(r.version, installed)) throw SecurityException("The file isn't newer than what you have")
            _state.value = UpdateState.Loading(r, 0f)
            // Asked first: without the right signature there is no reason to load the rest.
            val proof = http.newCall(request(r.proof).build()).execute().use { a -> if (!a.isSuccessful) throw IOException("GitHub answered ${a.code}"); a.body?.source()?.let { s -> s.request(200); s.buffer.readUtf8(minOf(s.buffer.size, 200)) }.orEmpty().trim() }
            val signed = proof.length == 128 && runCatching { Ed25519.verify(key.hexToBytes(), Releases.signed(r.version, r.sha256), proof.hexToBytes()) }.getOrDefault(false)
            if (!signed) throw SecurityException("The file is signed by somebody else, so it wasn't loaded")
            val setup = File(folder.apply { mkdirs() }, "fetch-${r.version.filter { it.isLetterOrDigit() || it == '.' }}.exe")
            if (!(setup.length() == r.size && hash(setup) == r.sha256)) download(r, setup)
            _state.value = UpdateState.Installing(r)
            run(setup)
        } catch (e: Exception) {
            if (e is CancellationException) { _state.value = UpdateState.Ready(r); throw e }
            _state.value = UpdateState.Failed(plain(e, "The download stopped"), r)
        } finally { one.unlock() }
    }

    private fun request(url: String) = Request.Builder().url(url).header("User-Agent", "Fetch")

    private suspend fun download(r: Release, to: File) {
        folder.listFiles()?.forEach { it.delete() }
        val part = File(folder, "part")
        val sum = MessageDigest.getInstance("SHA-256")
        http.newCall(request(r.url).build()).execute().use { answer ->
            if (!answer.isSuccessful) throw IOException("GitHub answered ${answer.code}")
            val from = answer.body?.byteStream() ?: throw IOException("The file is empty")
            part.outputStream().use { out ->
                val b = ByteArray(64 * 1024)
                var done = 0L
                var shown = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = from.read(b)
                    if (n < 0) break
                    done += n
                    if (done > r.size) throw SecurityException("The file is longer than announced, so it was thrown away")
                    out.write(b, 0, n); sum.update(b, 0, n)
                    if (done - shown > r.size / 200) { shown = done; _state.value = UpdateState.Loading(r, done / r.size.toFloat()) }
                }
                if (done < r.size) throw IOException("The download stopped too early")
            }
        }
        if (sum.digest().toHex() != r.sha256) { part.delete(); throw SecurityException("The file isn't the one GitHub announced, so it was thrown away") }
        if (!part.takePlaceOf(to)) throw IOException("There is no room for the file")
    }

    private fun hash(f: File): String {
        val sum = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s -> val b = ByteArray(64 * 1024); while (true) { val n = s.read(b); if (n < 0) break; sum.update(b, 0, n) } }
        return sum.digest().toHex()
    }

    /** Waits until Fetch is gone, installs without questions and starts it again, whichever version it then is. */
    private fun replace(setup: File) {
        val program = Computer.program ?: throw IOException("This copy of Fetch wasn't installed, so it can't be replaced")
        val steps = "Wait-Process -Id \$env:FETCH_PID -Timeout 60 -ErrorAction SilentlyContinue; Start-Process -FilePath \$env:FETCH_SETUP -ArgumentList '/passive','/norestart' -Wait; Start-Process -FilePath \$env:FETCH_PROGRAM"
        ProcessBuilder(File(System.getenv("SystemRoot") ?: "C:\\Windows", "System32\\WindowsPowerShell\\v1.0\\powershell.exe").path, "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-Command", steps).apply {
            environment()["FETCH_PID"] = ProcessHandle.current().pid().toString()
            environment()["FETCH_SETUP"] = setup.absolutePath
            environment()["FETCH_PROGRAM"] = program
            directory(File(System.getProperty("user.home")))
            redirectErrorStream(true); redirectOutput(ProcessBuilder.Redirect.DISCARD)
        }.start()
        quit()
    }

    private fun plain(e: Exception, otherwise: String): String = when (e) {
        is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketTimeoutException -> "GitHub can't be reached"
        is IOException, is SecurityException -> e.message ?: otherwise
        else -> otherwise
    }

    private const val MAX_ANSWER = 1024L * 1024
}
