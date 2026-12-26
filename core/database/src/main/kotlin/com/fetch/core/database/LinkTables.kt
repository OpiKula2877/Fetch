package com.fetch.core.database

import androidx.room.RoomDatabase
import androidx.room.immediateTransaction
import androidx.room.useReaderConnection
import androidx.room.useWriterConnection
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/**
 * What a computer linked to this phone gets a copy of, column by column. Everything not listed stays on the phone,
 * and [NEVER] says so for each: a test fails when a table or column is in neither.
 */
object LinkTables {
    /**
     * Some columns of a table that travel together. Large pictures are parts of their own, so a new "last seen"
     * doesn't send them again. [base]: the part holding the rest of the row, always sent along.
     */
    class Part(val name: String, val table: String, val keys: List<String>, val columns: List<String>, val base: String? = null) {
        val all: List<String> get() = keys + columns
    }

    private fun part(table: String, keys: String, columns: String, name: String = table, base: String? = null) =
        Part(name, table, keys.words(), columns.words(), base)
    private fun String.words() = split(' ').filter { it.isNotEmpty() }

    /** In the order a new computer gets them: first what the lists need, then messages from new to old, then the rest. */
    val PARTS: List<Part> = listOf(
        part("contacts", "id", "dhKey inboxKey displayName about state verified safetyCode presence lastSeen addedAt introducedBy requestedAt lookJson nickname noStories"),
        part("conversations", "id", "type title peerId muted pinned archived disappearingSeconds background lastMessageAt groupJson myRole left serverId sharedBackground sharedAt sharedBy backgroundMode look sharedLook sharedPicture"),
        part("servers", "id", "name dhKey inboxKey status epoch term activeHost hosting lastBeat syncedAt note notify position joinedAt ownKeys myId myName turnedOff standIn standBeat"),
        part("group_members", "groupId memberId", "displayName role introducedBy"),
        part("servers", "id", "stateJson privateJson myAvatar", "servers.state", "servers"),
        part("contacts", "id", "avatar", "contacts.avatar", "contacts"),
        part("conversations", "id", "avatar", "conversations.avatar", "conversations"),
        part("server_assets", "serverId assetKey", "data seq"),
        part("server_invite_codes", "inviteId", "serverId code"),
        part("calls", "id", "conversationId callerId incoming video outcome startedAt durationMs seen"),
        part("scheduled", "id", "conversationId text fxJson replyTo threadRoot at createdAt"),
        part(
            "messages", "id",
            "conversationId senderId mine kind body createdAt receivedAt editedAt deleted state replyToId threadRootId expiresIn expiresAt attachmentJson system seq readAt senderName extraJson pinnedAt fx fxAt fxRef forwarded",
        ),
        part("reactions", "messageId senderId emoji", "at"),
        part("poll_votes", "messageId senderId choice", ""),
        part("contacts", "id", "banner motion", "contacts.more", "contacts"),
        part("stickers", "id", "name data sheet source origin favourite addedAt usedAt"),
        part("clips", "id", "name mime data durationMs source favourite addedAt"),
        part("stories", "id", "authorId mine at until seen gone hidden body liked"),
        part("story_views", "storyId viewerId", "at liked"),
        part("story_notes", "id", "storyId authorId byId name at text gone byTag tags"),
        part("streaks", "id", "fromDay log best seen"),
        part("kept_photos", "id", "day at body"),
    )

    /** Keys, the state of encrypted chats, and what only means something on the phone itself. "*" is the whole table. */
    val NEVER: Map<String, Set<String>> = mapOf(
        "contacts" to setOf("pendingEphemeral", "theirEphemeral", "speaks"),
        "conversations" to setOf("draft"),
        "servers" to setOf("secretsJson", "inviteCode"),
        "sessions" to setOf("*"), "sender_chains" to setOf("*"), "server_keys" to setOf("*"), "server_log" to setOf("*"), "server_waiting" to setOf("*"),
        "outbox" to setOf("*"), "sequences" to setOf("*"), "processed_events" to setOf("*"), "pending_frames" to setOf("*"),
        "files" to setOf("*"),
        "linked_computers" to setOf("*"), "link_changes" to setOf("*"), "link_done" to setOf("*"), "link_waiting" to setOf("*"), "link_state" to setOf("*"),
    )

    fun part(name: String): Part? = PARTS.firstOrNull { it.name == name }

    // ───────────────────────── noticing changes ─────────────────────────

    /** Between the columns of a key. No id has it. */
    const val SEP = '\u001f'
    private const val LINKED = "EXISTS(SELECT 1 FROM linked_computers WHERE removedAt IS NULL)"

    private fun key(row: String, p: Part) = p.keys.joinToString(" || char(${SEP.code}) || ") { "$row.`$it`" }
    /** Two statements and not OR REPLACE: the statement that fired the trigger would override how that conflict is handled. */
    private fun note(row: String, p: Part) =
        "DELETE FROM link_changes WHERE part = '${p.name}' AND `key` = ${key(row, p)}; INSERT INTO link_changes(part, `key`) VALUES('${p.name}', ${key(row, p)});"

    /** Name to statement. They cost next to nothing until a computer is linked. */
    val TRIGGERS: Map<String, String> = buildMap {
        PARTS.groupBy { it.table }.forEach { (table, parts) ->
            fun add(what: String, on: String, whenever: String, body: String) {
                val name = "link_${table}_$what"
                put(name, "CREATE TRIGGER $name AFTER $on ON `$table` WHEN $whenever BEGIN $body END")
            }
            add("new", "INSERT", LINKED, parts.joinToString(" ") { note("NEW", it) })
            add("gone", "DELETE", LINKED, parts.filter { it.base == null }.joinToString(" ") { note("OLD", it) })
            parts.filter { it.columns.isNotEmpty() }.forEach { p ->
                val differs = p.columns.joinToString(" OR ") { "OLD.`$it` IS NOT NEW.`$it`" }
                add("set_${p.name.substringAfter('.', "base")}", "UPDATE", "($differs) AND $LINKED", note("NEW", p))
            }
        }
    }

    val installer = object : RoomDatabase.Callback() {
        override fun onOpen(connection: SQLiteConnection) {
            val here = HashMap<String, String>()
            connection.prepare("SELECT name, sql FROM sqlite_master WHERE type = 'trigger' AND name LIKE 'link!_%' ESCAPE '!'").use { while (it.step()) here[it.getText(0)] = it.getText(1) }
            here.filter { (name, sql) -> TRIGGERS[name] != sql }.keys.forEach { connection.execSQL("DROP TRIGGER `$it`") }
            TRIGGERS.filter { (name, sql) -> here[name] != sql }.values.forEach { connection.execSQL(it) }
        }
    }

    private inline fun <R> SQLiteStatement.use(block: (SQLiteStatement) -> R): R = try { block(this) } finally { close() }
}

/** One row of a [LinkTables.Part], or the news that it is gone when [values] is null. */
class LinkRow(val part: LinkTables.Part, val key: List<String>, val values: Array<Any?>?) {
    operator fun get(column: String): Any? = values?.get(part.all.indexOf(column))
    operator fun set(column: String, v: Any?) { values?.set(part.all.indexOf(column), v) }
    val size: Int get() = values?.sumOf { v -> when (v) { is ByteArray -> v.size; is String -> v.length; else -> 8 } } ?: 40
}

/** Reads and writes rows of the parts, for the copy on a linked computer. */
class LinkCopier(private val db: FetchDatabase) {
    private fun read(s: SQLiteStatement, p: LinkTables.Part, from: Int = 0): LinkRow {
        val v = Array<Any?>(p.all.size) { i ->
            val at = i + from
            when (s.getColumnType(at)) {
                androidx.sqlite.SQLITE_DATA_NULL -> null
                androidx.sqlite.SQLITE_DATA_INTEGER -> s.getLong(at)
                androidx.sqlite.SQLITE_DATA_FLOAT -> s.getDouble(at)
                androidx.sqlite.SQLITE_DATA_BLOB -> s.getBlob(at)
                else -> s.getText(at)
            }
        }
        return LinkRow(p, p.keys.indices.map { v[it].toString() }, v)
    }

    private fun bind(s: SQLiteStatement, at: Int, v: Any?) = when (v) {
        null -> s.bindNull(at)
        is Long -> s.bindLong(at, v)
        is Double -> s.bindDouble(at, v)
        is ByteArray -> s.bindBlob(at, v)
        else -> s.bindText(at, v as String)
    }

    /** The rows as they are now. Gone ones come back without values. */
    suspend fun rows(p: LinkTables.Part, keys: List<List<String>>): List<LinkRow> = db.useReaderConnection { c ->
        c.usePrepared("SELECT ${p.all.joinToString { "`$it`" }} FROM `${p.table}` WHERE ${p.keys.joinToString(" AND ") { "`$it` = ?" }}") { s ->
            keys.map { k ->
                s.reset()
                k.forEachIndexed { i, v -> s.bindText(i + 1, v) }
                if (s.step()) read(s, p) else LinkRow(p, k, null)
            }
        }
    }

    /** Rows before [before], newest first, with the number of the last one, until they are [most] bytes together. */
    suspend fun older(p: LinkTables.Part, before: Long, limit: Int, most: Int): Pair<List<LinkRow>, Long?> = db.useReaderConnection { c ->
        c.usePrepared("SELECT rowid, ${p.all.joinToString { "`$it`" }} FROM `${p.table}` WHERE rowid < ? ORDER BY rowid DESC LIMIT ?") { s ->
            s.bindLong(1, before); s.bindLong(2, limit.toLong())
            val out = ArrayList<LinkRow>()
            var bytes = 0
            var last: Long? = null
            while (bytes < most && s.step()) { last = s.getLong(0); out += read(s, p, 1).also { bytes += it.size } }
            out to last
        }
    }

    suspend fun count(p: LinkTables.Part, before: Long): Long = db.useReaderConnection { c ->
        c.usePrepared("SELECT COUNT(*) FROM `${p.table}` WHERE rowid < ?") { s -> s.bindLong(1, before); s.step(); s.getLong(0) }
    }

    /** Writes [rows] and [state] at once, or nothing of it. */
    suspend fun apply(rows: List<LinkRow>, state: Map<String, String>) {
        db.useWriterConnection { c ->
            c.immediateTransaction {
                // The rest of a row goes first: its pictures only add to it.
                rows.sortedBy { it.part.base != null }.groupBy { it.part to (it.values != null) }.forEach { (kind, list) ->
                    val (p, there) = kind
                    val same = p.keys.joinToString(" AND ") { "`$it` = ?" }
                    when {
                        !there && p.base != null -> Unit
                        !there -> usePrepared("DELETE FROM `${p.table}` WHERE $same") { s ->
                            list.forEach { r -> s.reset(); r.key.forEachIndexed { i, v -> s.bindText(i + 1, v) }; s.step() }
                        }
                        p.base != null -> usePrepared("UPDATE `${p.table}` SET ${p.columns.joinToString { "`$it` = ?" }} WHERE $same") { s ->
                            list.forEach { r ->
                                s.reset()
                                p.columns.forEachIndexed { i, n -> bind(s, i + 1, r[n]) }
                                r.key.forEachIndexed { i, v -> s.bindText(p.columns.size + i + 1, v) }
                                s.step()
                            }
                        }
                        else -> {
                            val clash = if (p.columns.isEmpty()) "NOTHING" else "UPDATE SET " + p.columns.joinToString { "`$it` = excluded.`$it`" }
                            usePrepared("INSERT INTO `${p.table}`(${p.all.joinToString { "`$it`" }}) VALUES(${p.all.joinToString { "?" }}) ON CONFLICT(${p.keys.joinToString { "`$it`" }}) DO $clash") { s ->
                                list.forEach { r -> s.reset(); r.values!!.forEachIndexed { i, v -> bind(s, i + 1, v) }; s.step() }
                            }
                        }
                    }
                }
                usePrepared("INSERT OR REPLACE INTO link_state(name, value) VALUES(?, ?)") { s ->
                    state.forEach { (k, v) -> s.reset(); s.bindText(1, k); s.bindText(2, v); s.step() }
                }
            }
        }
        db.invalidationTracker.refreshAsync()
    }

    companion object {
        /** [names] of columns travel along, so a computer and a phone of different versions still understand each other. */
        fun write(rows: List<LinkRow>): ByteArray {
            val out = ByteArrayOutputStream()
            DataOutputStream(out).use { d ->
                val groups = rows.groupBy { it.part }
                d.writeInt(groups.size)
                groups.forEach { (p, list) ->
                    d.writeUTF(p.name)
                    d.writeByte(p.keys.size)
                    d.writeByte(p.all.size)
                    p.all.forEach(d::writeUTF)
                    d.writeInt(list.size)
                    list.forEach { r ->
                        d.writeBoolean(r.values != null)
                        r.values?.forEach { value(d, it) } ?: r.key.forEach { value(d, it) }
                    }
                }
            }
            return out.toByteArray()
        }

        private fun value(d: DataOutputStream, v: Any?) = when (v) {
            null -> d.writeByte(0)
            is Long -> { d.writeByte(1); d.writeLong(v) }
            is Double -> { d.writeByte(2); d.writeDouble(v) }
            is ByteArray -> { d.writeByte(4); d.writeInt(v.size); d.write(v) }
            else -> { d.writeByte(3); (v as String).toByteArray().let { d.writeInt(it.size); d.write(it) } }
        }

        fun read(data: ByteArray): List<LinkRow> {
            val d = DataInputStream(data.inputStream())
            fun bytes(): ByteArray { val n = d.readInt(); require(n in 0..data.size) { "Broken rows" }; return ByteArray(n).also(d::readFully) }
            fun value(): Any? = when (val t = d.readByte().toInt()) {
                0 -> null
                1 -> d.readLong()
                2 -> d.readDouble()
                3 -> bytes().decodeToString()
                4 -> bytes()
                else -> error("Broken rows: $t")
            }
            val out = ArrayList<LinkRow>()
            repeat(d.readInt()) {
                val p = LinkTables.part(d.readUTF())
                val keys = d.readByte().toInt()
                val names = List(d.readByte().toInt()) { d.readUTF() }
                repeat(d.readInt()) {
                    if (d.readBoolean()) {
                        val got = names.map { value() }
                        // Columns only one side knows are left out or empty.
                        if (p != null && p.keys.all { it in names }) {
                            val v = Array(p.all.size) { i -> names.indexOf(p.all[i]).let { at -> if (at < 0) null else got[at] } }
                            out += LinkRow(p, p.keys.indices.map { v[it].toString() }, v)
                        }
                    } else {
                        val k = List(keys) { value().toString() }
                        if (p != null && k.size == p.keys.size) out += LinkRow(p, k, null)
                    }
                }
            }
            return out
        }
    }
}
