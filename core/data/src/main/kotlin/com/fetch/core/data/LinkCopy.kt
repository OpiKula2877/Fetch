package com.fetch.core.data

import com.fetch.core.crypto.sha256
import com.fetch.core.crypto.toHex
import com.fetch.core.data.engine.AttachmentCodec
import com.fetch.core.database.FetchDatabase
import com.fetch.core.database.LinkCopier
import com.fetch.core.database.LinkRow
import com.fetch.core.database.LinkTables
import com.fetch.core.protocol.HostPrivateW
import com.fetch.core.protocol.WireJson
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** The copy a linked computer keeps of what is on the phone: gives out rows there, takes them in here. */
@Singleton
class LinkCopy @Inject constructor(private val db: FetchDatabase, private val media: MediaRepository, private val stories: StoryRepository) {
    private val copier = LinkCopier(db)
    private val dao = db.link()

    // ───────────────────────── phone ─────────────────────────

    /** Rows, and from where to go on: [seq] in the list of changes, [back] in what was there before. */
    class Batch(val data: ByteArray, val seq: Long, val back: String, val left: Long, val count: Int)

    /** Null if there is nothing to tell. A computer that asks for the first time has a [seq] below zero. */
    suspend fun next(seq: Long, back: String, again: List<String> = emptyList()): Batch? {
        val rows = ArrayList<LinkRow>()
        var bytes = 0
        fun add(list: List<LinkRow>) = list.forEach { rows += it; bytes += it.size }
        val from = if (seq < 0) dao.last() else seq
        var now = from
        for (one in again.take(200)) one.split(LinkTables.SEP).let { k -> LinkTables.part(k[0])?.takeIf { k.size == it.keys.size + 1 }?.let { add(gather(it, listOf(k.drop(1)))) } }
        // What changed goes first: it is what people wait for.
        while (bytes < MOST) {
            val changes = dao.changes(now, 40)
            if (changes.isEmpty()) break
            changes.groupBy { it.part }.forEach { (name, list) -> LinkTables.part(name)?.let { p -> add(gather(p, list.map { it.key.split(LinkTables.SEP) })) } }
            now = changes.last().seq
        }
        var (part, before) = place(back)
        while (bytes < MOST && part < LinkTables.PARTS.size) {
            val p = LinkTables.PARTS[part]
            val (list, last) = copier.older(p, before, 200, MOST - bytes)
            add(withBase(p, list))
            if (last == null || list.size < 200 && bytes < MOST) { part++; before = Long.MAX_VALUE } else before = last
        }
        val on = if (part >= LinkTables.PARTS.size) DONE else "$part:$before"
        if (rows.isEmpty() && on == back && now == seq) return null
        rows.forEach(::leaving)
        // A row may have changed several times, or be here twice because its pictures brought it along.
        val once = LinkedHashMap<String, LinkRow>().apply { rows.forEach { put(it.part.name + LinkTables.SEP + it.key.joinToString(LinkTables.SEP.toString()), it) } }.values.toList()
        return Batch(LinkCopier.write(once), now, on, if (on == DONE) 0 else left(part, before), once.size)
    }

    private suspend fun gather(p: LinkTables.Part, keys: List<List<String>>): List<LinkRow> {
        val rows = copier.rows(p, keys.filter { it.size == p.keys.size })
        return withBase(p, rows)
    }

    /** Pictures mean nothing to a computer that hasn't heard of whom they belong to. */
    private suspend fun withBase(p: LinkTables.Part, rows: List<LinkRow>): List<LinkRow> {
        val base = p.base?.let(LinkTables::part) ?: return rows
        return copier.rows(base, rows.filter { it.values != null }.map { it.key }) + rows.filter { it.values != null }
    }

    /** How much is still to come, roughly, in messages. */
    private suspend fun left(part: Int, before: Long): Long {
        val at = LinkTables.PARTS.indexOfFirst { it.name == "messages" }
        return if (part > at) 0 else copier.count(LinkTables.PARTS[at], if (part == at) before else Long.MAX_VALUE)
    }

    private fun place(back: String): Pair<Int, Long> = when (back) {
        "" -> 0 to Long.MAX_VALUE
        DONE -> LinkTables.PARTS.size to 0
        else -> back.split(':').let { (it[0].toIntOrNull() ?: 0) to (it.getOrNull(1)?.toLongOrNull() ?: Long.MAX_VALUE) }
    }

    /** Takes out what means nothing or is nobody's business outside the phone. */
    private fun leaving(r: LinkRow) {
        if (r.values == null) return
        when (r.part.name) {
            "messages" -> AttachmentCodec.decode(r["attachmentJson"] as String?)?.let { r["attachmentJson"] = it.copy(localPath = null).encode() }
            "conversations" -> listOf("background", "sharedBackground").forEach { c ->
                (r[c] as String?)?.takeIf { it.startsWith(PICTURE) }?.let { r[c] = ON_PHONE + it.substringAfterLast('/') }
            }
            // A bot signs with a key of its own; only its rules are for looking at.
            "servers.state" -> (r["privateJson"] as String?)?.let { text ->
                r["privateJson"] = runCatching { WireJson.decodeFromString(HostPrivateW.serializer(), text) }.getOrNull()
                    ?.let { p -> WireJson.encodeToString(HostPrivateW.serializer(), p.copy(bots = p.bots.map { it.copy(key = null) })) }
            }
        }
    }

    /** The file behind something a computer asks for. Only what a chat shows can be asked for, never a path. */
    suspend fun file(kind: String, id: String): File? = when (kind) {
        MediaRepository.IN_MESSAGE -> db.messages().get(id)?.takeIf { !it.deleted }?.let { media.fetch(id) }
        BACKGROUND, SHARED -> db.conversations().get(id)?.let { if (kind == SHARED) it.sharedBackground else it.background }
            ?.takeIf { it.startsWith(PICTURE) }?.let { File(it.removePrefix(PICTURE).substringBefore('?')) }
        StoryRepository.PICTURE -> stories.picture(id)
        StoryRepository.SOUND -> stories.sound(id)
        StoryRepository.FILM -> stories.film(id)
        StoryRepository.OVER -> stories.over(id)
        else -> null
    }?.takeIf { it.exists() && it.length() <= LARGEST }

    // ───────────────────────── computer ─────────────────────────

    /** What had come when this was called has to be ours before anything after it: [state] says how far we are. */
    suspend fun take(data: ByteArray, state: Map<String, String>): List<LinkRow> {
        val rows = LinkCopier.read(data)
        rows.forEach { r ->
            if (r.values == null) return@forEach
            when (r.part.name) {
                "messages" -> AttachmentCodec.decode(r["attachmentJson"] as String?)?.let { a ->
                    val here = AttachmentCodec.decode(db.messages().get(r.key[0])?.attachmentJson)?.localPath
                    if (here != null) r["attachmentJson"] = a.copy(localPath = here).encode()
                }
                "conversations" -> listOf("background", "sharedBackground").forEach { c ->
                    (r[c] as String?)?.takeIf { it.startsWith(ON_PHONE) }?.let { v -> kept(v).takeIf { it.exists() }?.let { r[c] = PICTURE + it.absolutePath } }
                }
            }
        }
        copier.apply(rows, state)
        return rows
    }

    /** Where the picture behind [value] is kept here. A phone may use the same name for another picture later. */
    private fun kept(value: String): File {
        val name = value.removePrefix(ON_PHONE)
        return media.placeFor(if (name.startsWith("bg_")) name else "wall_${sha256(value.toByteArray()).toHex().take(24)}.jpg")
    }

    /** Backgrounds that are still only on the phone. */
    suspend fun missing(rows: List<LinkRow>): List<Triple<String, String, String>> = rows.filter { it.part.name == "conversations" && it.values != null }.flatMap { r ->
        listOf("background" to BACKGROUND, "sharedBackground" to SHARED).mapNotNull { (c, kind) -> (r[c] as String?)?.takeIf { it.startsWith(ON_PHONE) }?.let { Triple(r.key[0], kind, it) } }
    }

    suspend fun fill(conversationId: String, kind: String, value: String, data: ByteArray) {
        val file = kept(value).apply { writeBytes(data) }
        val now = db.conversations().get(conversationId) ?: return
        if (kind == SHARED) { if (now.sharedBackground == value) db.conversations().fillShared(conversationId, PICTURE + file.absolutePath, now.sharedAt) }
        else if (now.background == value) db.conversations().setBackground(conversationId, PICTURE + file.absolutePath)
    }

    companion object {
        const val ON_PHONE = "phone:"
        const val DONE = "done"
        const val BACKGROUND = "background"
        const val SHARED = "shared"
        private const val PICTURE = "image:"
        /** One answer carries about this much before it is packed. */
        private const val MOST = 400_000
        private const val LARGEST = 24L * 1024 * 1024
    }
}
