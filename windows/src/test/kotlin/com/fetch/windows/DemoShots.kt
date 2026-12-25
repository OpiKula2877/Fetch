package com.fetch.windows

import com.fetch.core.database.FetchDatabase
import com.fetch.core.database.StoryEntity
import com.fetch.core.model.MessageKind
import com.fetch.core.model.ProfileLook
import com.fetch.core.protocol.Body
import com.fetch.core.protocol.WireJson
import com.fetch.feature.settings.SettingsPage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.system.exitProcess

/**
 * By hand: the pictures of the Windows version for the README, from the made-up account that `DemoData` filled a phone
 * with. It talks to nobody. `DemoShots <new home> <backup> <password> <folder with the phone's pictures>`
 */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
object DemoShots {
    @Suppress("UNCHECKED_CAST")
    private fun <T> Any.hidden(name: String): T = javaClass.getDeclaredField(name).also { it.isAccessible = true }.get(this) as T

    @JvmStatic fun main(args: Array<String>) {
        val home = File(args[0]); val folder = File(home, "accounts/nox")
        require(!home.exists()) { "$home is already there" }
        val sid: String
        runBlocking {
            Account("nox", folder, Quiet).let { it.parts.backup.restore(args[2], File(args[1]).inputStream()); it.close() }
            val a = Account("nox", folder, Quiet)
            a.parts.settings.update { it.copy(relays = listOf("ws://127.0.0.1:9"), checkUpdates = false, accent = 0xFFA98BFF, accent2 = 0) }
            sid = a.parts.servers.servers().first().single().id
            // The pictures lay somewhere else on the phone.
            val media = File(folder, "demo").apply { mkdirs() }
            val db: FetchDatabase = a.parts.database
            val rooms = listOf("memes", "gta", "cursed").map { "srv:$sid:$it" } + a.parts.chats.conversations().first().map { it.id }
            rooms.distinct().forEach { c -> db.messages().observeTimeline(c, 200).first().forEach { m ->
                val json = m.attachmentJson ?: return@forEach
                val name = Regex("demo_([\\w.]+)").find(json)?.groupValues?.get(1) ?: return@forEach
                val file = File(media, name); if (!file.exists()) File(args[3], name).takeIf { it.exists() }?.copyTo(file) ?: file.writeBytes(ByteArray(900))
                db.messages().setAttachment(m.id, json.replace(Regex("\"localPath\":\"[^\"]*\""), "\"localPath\":\"" + file.path.replace('\\', '/') + "\""))
            } }
            // Stories aren't in a backup.
            val people = a.parts.chats.contacts().first().associate { it.displayName to it.id }; val now = System.currentTimeMillis()
            listOf("QuackOverflow" to false, "TutanLagmun" to false, "Miso" to false, "Kong" to true).forEachIndexed { i, (name, seen) ->
                val id = "%032x".format(i + 1); val at = now - (i + 1) * 1_500_000L
                val b = Body.Story(id, at, at + 86_400_000L, name, picture = Body.Media(mime = "image/jpeg", size = 1))
                db.stories().put(StoryEntity(id, people.getValue(name), false, at, b.until, seen, body = WireJson.encodeToString(Body.serializer(), b)))
            }
            a.close()
        }
        val desk = Desk(home, { Quiet })
        desk.change { it.copy(rightWidth = 320) }
        val a = desk.current.value!!
        fun here() = runBlocking {
            val far = System.currentTimeMillis() + 3_600_000
            a.parts.engine.hidden<Any>("pool").hidden<MutableStateFlow<List<com.fetch.core.model.RelayStatus>>>("_status").let { r -> r.value = r.value.map { it.copy(state = com.fetch.core.model.RelayState.CONNECTED) } }
            val people = a.parts.servers.server(sid).first()!!.state!!.members.map { it.id }.dropLast(2)
            a.parts.servers.hidden<Any>("engine").hidden<Any>("core").hidden<MutableStateFlow<Map<String, Map<String, Long>>>>("_online").value = mapOf(sid to people.associateWith { far })
            a.parts.chats.contacts().first().take(3).forEach { a.parts.database.contacts().setPresence(it.id, "ONLINE", System.currentTimeMillis()) }
        }
        val kong = runBlocking { a.parts.chats.contacts().first().first { it.displayName == "Kong" }.id }
        val pages = listOf(
            "server" to Paths.conversation("srv:$sid:memes"), "chat" to Paths.conversation("dm:$kong"), "contact" to Paths.contact(kong),
            "profile" to Paths.settings(SettingsPage.PROFILE), "look" to Paths.settings(SettingsPage.APPEARANCE),
        )
        val sizes = if (args.getOrNull(4) == "sizes") listOf(560 to 900, 1180 to 760, 1900 to 1000) else listOf(1360 to 820)
        sizes.forEach { (w, h) -> stage(desk, w, h, if (sizes.size > 1) 1f else 2f) {
            waitText("Kong")
            pages.forEach { (name, path) -> here(); ui.runOnUiThread { keys.go(path) }; rest(1500); here(); rest(400); shot("demo/$name" + if (sizes.size > 1) "-$w" else "") }
        } }
        desk.close()
        exitProcess(0)
    }
}
