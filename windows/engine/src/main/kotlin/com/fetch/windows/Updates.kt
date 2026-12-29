package com.fetch.windows

import com.fetch.core.common.bytesOnceFree
import com.fetch.core.common.takePlaceOf
import com.fetch.core.crypto.Ed25519
import com.fetch.core.crypto.hexToBytes
import com.fetch.core.crypto.toHex
import com.fetch.core.data.quiet
import com.fetch.core.data.shownUpdate
import com.fetch.core.model.Release
import com.fetch.core.model.UpdateState
import com.fetch.core.protocol.Releases
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * New versions, straight from the project's releases on GitHub. Windows doesn't check who made an installer, so
 * Fetch does: it runs only one that hashes to what GitHub says and is signed, together with its version, by our key.
 * As on the phone it is loaded quietly, and only one that lies here complete is worth a question.
 */
object Updates {
    @Serializable
    private data class Kept(
        val checked: Long = 0, val found: String? = null, val mark: String? = null,
        /** When somebody last said "Next time", and when a card in the corner last asked. */
        val since: Long = 0, val told: Long = 0,
        /** The signature of the installer that lies here, and the hash of one that was thrown away. */
        val proof: String = "", val refused: String? = null,
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val http by lazy { OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build() }
    private val one = Mutex()
    /** Work goes on when the screen that asked for it is gone. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var file: File? = null
    private var kept = Kept()
    private var folder = File(System.getProperty("java.io.tmpdir"), "fetch-updates")

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Current(0))
    val state: StateFlow<UpdateState> = _state.asStateFlow()
    private val since = MutableStateFlow(0L)

    /** What the screens show, see [shownUpdate]. */
    fun shown(minutes: Flow<Int>): Flow<UpdateState?> = shownUpdate(state, since, minutes)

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
        file = File(home, "updates.json").also { f -> kept = runCatching { json.decodeFromString(Kept.serializer(), f.bytesOnceFree()!!.decodeToString()) }.getOrDefault(Kept()) }
        since.value = kept.since
        _state.value = UpdateState.Current(kept.checked)
        // The installer that brought us here has done its work.
        runCatching { folder.listFiles()?.filter { it.name == "part" || it.name == name(installed) }?.forEach { it.delete() } }
    }

    @Synchronized
    private fun keep(f: (Kept) -> Kept) {
        kept = f(kept)
        runCatching { file?.apply { parentFile.mkdirs() }?.writeText(json.encodeToString(Kept.serializer(), kept)) }
    }

    /** "Next time": asks again after the time chosen in the settings. */
    fun askLater() {
        val at = System.currentTimeMillis()
        keep { it.copy(since = at) }
        since.value = at
        (_state.value as? UpdateState.Failed)?.release?.let { _state.value = UpdateState.Ready(it) }
    }

    /** Whether a card in the corner should ask now. It goes away by itself, so unlike a notification on a phone it comes again. */
    fun due(minutes: Int, now: Long = System.currentTimeMillis()): Boolean = _state.value is UpdateState.Ready && !quiet(kept.since, minutes, now) && !quiet(kept.told, minutes, now)
    fun told() = keep { it.copy(told = System.currentTimeMillis()) }

    /** As on the phone: asks not sooner than [atLeast] after the last answer, unless somebody wants to know [now], and loads what is newer. */
    suspend fun check(now: Boolean, atLeast: Long) = scope.launch {
        if (!one.tryLock()) return@launch
        try {
            if (_state.value is UpdateState.Installing) return@launch
            val found = if (now || Releases.due(kept.checked, System.currentTimeMillis(), atLeast)) look(now) else known()
            if (found != null) load(found, now)
        } finally { one.unlock() }
    }.join()

    private fun known(): Release? = kept.found?.let { runCatching { Releases.newerForWindows(it, installed, home) }.getOrNull() }

    private fun look(now: Boolean): Release? {
        val before = _state.value
        try {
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
            if (found == null) { folder.deleteRecursively(); _state.value = UpdateState.Current(at) }
            return found
        } catch (e: Exception) {
            _state.value = if (now) UpdateState.Failed(plain(e, "Couldn't ask GitHub"), null) else before
            return if (now) null else known()
        }
    }

    private fun name(version: String) = "fetch-${version.filter { it.isLetterOrDigit() || it == '.' }}.exe"
    private fun signed(r: Release, proof: String) = proof.length == 128 && runCatching { Ed25519.verify(key.hexToBytes(), Releases.signed(r.version, r.sha256), proof.hexToBytes()) }.getOrDefault(false)

    /** Makes sure that [r] lies here complete, and signed by us. */
    private fun load(r: Release, now: Boolean): File? {
        val setup = File(folder.apply { mkdirs() }, name(r.version))
        val before = _state.value
        if (setup.length() == r.size && (before is UpdateState.Ready && before.release == r || before is UpdateState.Failed && !before.silent && before.release == r)) return setup
        if (!now && kept.refused == r.sha256) { _state.value = UpdateState.Failed("The newer version can't be used", r, silent = true); return null }
        return try {
            // Asked first: without the right signature there is no reason to load the rest.
            if (!signed(r, kept.proof)) {
                val proof = http.newCall(request(r.proof).build()).execute().use { a -> if (!a.isSuccessful) throw IOException("GitHub answered ${a.code}"); a.body?.source()?.let { s -> s.request(200); s.buffer.readUtf8(minOf(s.buffer.size, 200)) }.orEmpty().trim() }
                if (!signed(r, proof)) throw SecurityException("The file is signed by somebody else, so it wasn't loaded")
                keep { it.copy(proof = proof) }
            }
            if (!(setup.length() == r.size && hash(setup) == r.sha256)) download(r, setup)
            _state.value = UpdateState.Ready(r)
            setup
        } catch (e: Exception) {
            if (e is SecurityException) keep { it.copy(refused = r.sha256) }
            _state.value = UpdateState.Failed(plain(e, "The download stopped"), r, silent = true)
            null
        }
    }

    /** Runs the installer that lies here. */
    fun install() = scope.launch {
        one.withLock {
            if (_state.value is UpdateState.Installing) return@launch
            val r = known() ?: return@launch
            val setup = load(r, now = true) ?: return@launch
            try {
                if (hash(setup) != r.sha256 || !signed(r, kept.proof)) { setup.delete(); throw SecurityException("The file has changed, so it was thrown away") }
                _state.value = UpdateState.Installing(r)
                run(setup)
            } catch (e: Exception) { _state.value = UpdateState.Failed(plain(e, "It couldn't be installed"), r) }
        }
    }

    private fun request(url: String) = Request.Builder().url(url).header("User-Agent", "Fetch")

    /** Goes on where an earlier try stopped. */
    private fun download(r: Release, to: File) {
        val part = File(folder, "part-${r.sha256.take(16)}")
        folder.listFiles()?.filter { it != part }?.forEach { it.delete() }
        if (part.length() >= r.size) part.delete()
        var done = part.length()
        _state.value = UpdateState.Loading(r, done / r.size.toFloat())
        val sum = MessageDigest.getInstance("SHA-256")
        http.newCall(request(r.url).apply { if (done > 0) header("Range", "bytes=$done-") }.build()).execute().use { answer ->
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
        if (sum.digest().toHex() != r.sha256) { part.delete(); throw SecurityException("The file isn't the one GitHub announced, so it was thrown away") }
        if (!part.takePlaceOf(to)) throw IOException("There is no room for the file")
    }

    private fun hash(f: File): String = MessageDigest.getInstance("SHA-256").also { feed(f, it) }.digest().toHex()

    private fun feed(f: File, sum: MessageDigest) = f.inputStream().use { s -> val b = ByteArray(64 * 1024); while (true) { val n = s.read(b); if (n < 0) break; sum.update(b, 0, n) } }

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
    private const val STEP = 256L * 1024
}
