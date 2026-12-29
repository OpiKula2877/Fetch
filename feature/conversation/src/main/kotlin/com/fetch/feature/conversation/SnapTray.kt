package com.fetch.feature.conversation

import android.content.Context
import android.net.Uri
import com.fetch.core.data.MediaRepository
import com.fetch.core.data.engine.MessagingEngine
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** A photo on its way out, with what was drawn over it. */
data class Shot(val uri: Uri, val lines: List<Line> = emptyList(), /** Somebody's own file from the gallery, which stays where it is. */ val picked: Boolean = false)

/** The photos taken or chosen in one chat. */
data class Tray(
    val shots: List<Shot> = emptyList(),
    /** Null until something is written, so that the words waiting in the chat can become the caption. */
    val caption: String? = null,
    val view: View = View.NONE,
    /** How many are on their way. */
    val leaving: Int = 0,
    /** Why the last ones came back. */
    val problem: String? = null,
    /** What the ones that came back were an answer to. */
    val replyTo: String? = null,
    /** What they were to be sent as together, if some of them left already. */
    val pack: String? = null,
) {
    enum class View { NONE, CAMERA, REVIEW }
}

/**
 * Photos until they are sent. Those from the camera exist nowhere else, so they outlive a turned phone and a closed
 * chat, and one that couldn't be sent comes back instead of being lost.
 */
@Singleton
class SnapTray @Inject constructor(@ApplicationContext private val context: Context, private val media: MediaRepository) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val trays = ConcurrentHashMap<String, MutableStateFlow<Tray>>()
    /** One at a time, or they would arrive in any order. */
    private val door = Mutex()
    // Whatever lies there from an earlier run belongs to nobody any more.
    private val dir: File by lazy { File(context.cacheDir, "photos").apply { deleteRecursively() } }

    private fun tray(chat: String, thread: String?) = trays.getOrPut("$chat/${thread.orEmpty()}") { MutableStateFlow(Tray()) }

    fun of(chat: String, thread: String?): StateFlow<Tray> = tray(chat, thread).asStateFlow()
    fun change(chat: String, thread: String?, how: (Tray) -> Tray) = tray(chat, thread).update(how)

    fun newFile(): File = File(dir.apply { mkdirs() }, "${UUID.randomUUID()}.jpg")

    fun drop(chat: String, thread: String?, gone: List<Shot>) {
        val names = gone.map { it.uri }.toSet()
        change(chat, thread) { t -> t.copy(shots = t.shots.filter { it.uri !in names }) }
        gone.forEach(::delete)
    }

    private fun delete(shot: Shot) { if (!shot.picked) shot.uri.path?.let { File(it).delete() } }

    /** Sends everything in the tray, in the order it was taken. The caption goes under the last one. */
    fun send(chat: String, thread: String?, caption: String, replyTo: String?) {
        val t = tray(chat, thread)
        var all = emptyList<Shot>()
        var before: String? = null
        t.update { now -> all = now.shots; before = now.pack; now.copy(shots = emptyList(), caption = null, view = Tray.View.NONE, leaving = now.leaving + now.shots.size, problem = null, replyTo = null, pack = null) }
        go(t, chat, thread, all, caption, replyTo, before)
    }

    /** Sends photos another app gave us. Whatever waits in the tray of that chat stays there. */
    fun share(chat: String, shots: List<Shot>, caption: String) {
        val t = tray(chat, null)
        t.update { it.copy(leaving = it.leaving + shots.size) }
        go(t, chat, null, shots, caption, null, null)
    }

    private fun go(t: MutableStateFlow<Tray>, chat: String, thread: String?, all: List<Shot>, caption: String, replyTo: String?, before: String?) {
        if (all.isEmpty()) return
        val pack = before ?: MessagingEngine.newId().takeIf { all.size > 1 }
        scope.launch {
            door.withLock {
                all.forEachIndexed { i, shot ->
                    val answer = replyTo.takeIf { i == 0 }
                    val sent = runCatching {
                        val (jpeg, w, h) = finished(context, shot) ?: error("Couldn't read that image")
                        media.sendJpeg(chat, jpeg, w, h, if (i == all.lastIndex) caption else "", answer, thread, pack)
                    }
                    sent.exceptionOrNull()?.let { e ->
                        if (e is CancellationException) throw e
                        val left = all.drop(i)
                        t.update { it.copy(shots = left + it.shots, caption = it.caption ?: caption, view = if (it.view == Tray.View.CAMERA) it.view else Tray.View.REVIEW, leaving = it.leaving - left.size, problem = e.message ?: "Something went wrong", replyTo = answer, pack = pack) }
                        return@withLock
                    }
                    delete(shot)
                    t.update { it.copy(leaving = it.leaving - 1) }
                }
            }
        }
    }

    companion object {
        /** As many as fit into one go. A server takes more than thirty messages in ten seconds for a flood. */
        const val MOST = 20
    }
}
