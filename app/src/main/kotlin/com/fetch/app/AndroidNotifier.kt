package com.fetch.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.os.bundleOf
import androidx.core.graphics.drawable.IconCompat
import com.fetch.core.data.Notifier
import com.fetch.core.data.PlannedEvent
import com.fetch.core.data.UpdateRepository
import com.fetch.core.designsystem.UPDATE_LATER
import com.fetch.core.designsystem.UPDATE_READY
import com.fetch.core.data.engine.MessagingEngine
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AndroidNotifier @Inject constructor(@ApplicationContext private val context: Context) : Notifier {
    val manager: NotificationManager = context.getSystemService(NotificationManager::class.java)
    private val history = mutableMapOf<String, MutableList<Line>>()
    /** [thread]: the message it was written under. */
    private class Line(val text: String, val at: Long, val thread: String?)
    /** What each chat adds to the number on the app's icon. */
    private val counts = mutableMapOf<String, Int>()

    /** Only messages put a number on the app's icon. */
    fun createChannels() {
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(CHANNEL_MESSAGES, "Messages", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "New messages from contacts and groups"
                    enableVibration(true)
                },
                // Silent on purpose: the ringtone is played by [Ringer], so it stops the moment you answer.
                NotificationChannel(CHANNEL_CALLS, "Incoming calls", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Shown while somebody calls you"
                    setSound(null, null)
                    enableVibration(false)
                },
                NotificationChannel(CHANNEL_IN_CALL, "Current call", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shown while you are in a call"
                    setShowBadge(false)
                },
                NotificationChannel(CHANNEL_SERVICE, "Connection", NotificationManager.IMPORTANCE_MIN).apply {
                    description = "Shown while Fetch stays connected in the background"
                    setShowBadge(false)
                },
            ),
        )
        unmarked(CHANNEL_OTHER, "Requests, stories and updates", NotificationManager.IMPORTANCE_DEFAULT, OLD_REQUESTS)
        unmarked(CHANNEL_REMINDERS, "Missed calls and events", NotificationManager.IMPORTANCE_HIGH, CHANNEL_MESSAGES)
        // Takes along whatever of it still hangs there.
        manager.deleteNotificationChannel(OLD_REQUESTS)
    }

    /**
     * A channel that leaves the icon alone. Android keeps the mark of a channel that exists, so these are new ones;
     * what the user had set for the channel these notifications came through before, [from], goes on.
     */
    private fun unmarked(id: String, name: String, importance: Int, from: String) {
        if (manager.getNotificationChannel(id) != null) return
        val before = manager.getNotificationChannel(from)
        manager.createNotificationChannel(
            NotificationChannel(id, name, before?.importance ?: importance).apply {
                setShowBadge(false)
                if (before != null) { setSound(before.sound, before.audioAttributes); enableVibration(before.shouldVibrate()) }
            },
        )
    }

    /** Where a tap leads. Android takes two that differ only in what they carry for the same, so each says [what] it is for. */
    private fun to(what: String, vararg carries: Pair<String, Any?>): PendingIntent {
        val intent = Intent(context, HomeActivity::class.java).setData(Uri.fromParts("fetch", what, null))
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtras(bundleOf(*carries))
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /**
     * Shows one. Each stands on its own, so that a tap leads to what was tapped: of those that don't, Android makes a pile
     * that only opens the app. Since version 16 it does so anyway, unless they come with a pile of their own. Ours leads to the newest.
     */
    internal fun post(tag: String?, id: Int, pile: String, b: NotificationCompat.Builder) {
        val n = b.setGroup(if (PILES) pile else "$tag:$id").build()
        runCatching { manager.notify(tag, id, n); if (PILES) top(pile, n.contentIntent) }
    }

    private fun top(pile: String, to: PendingIntent?) {
        val n = NotificationCompat.Builder(context, CHANNEL_OTHER).setSmallIcon(R.drawable.ic_stat_fetch).setContentTitle("Fetch").setContentIntent(to)
            .setGroup(pile).setGroupSummary(true).setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN).build()
        manager.notify(PILE, pile.hashCode(), n)
    }

    private val main = Handler(Looper.getMainLooper())
    private val settling = Runnable {
        runCatching {
            manager.activeNotifications.groupBy { it.notification.group }.filterKeys { it == CHATS || it == OTHERS }.forEach { (pile, all) ->
                val (tops, rest) = all.partition { it.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0 }
                val newest = rest.maxByOrNull { it.postTime }?.notification?.contentIntent
                if (tops.isNotEmpty() && rest.isEmpty()) manager.cancel(PILE, pile.hashCode())
                else if (tops.isNotEmpty() && tops.first().notification.contentIntent != newest) top(pile, newest)
            }
        }
    }

    /** After some went away: no pile stays without anything in it, or leads to one that is gone. Android needs a moment to take them away. */
    fun settle() { if (PILES) { main.removeCallbacks(settling); main.postDelayed(settling, 300) } }

    /** Takes away all that [which] says, by its tag and what was noted on it. */
    private fun clear(which: (StatusBarNotification) -> Boolean) {
        runCatching { manager.activeNotifications.filter { it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 && which(it) }.forEach { manager.cancel(it.tag, it.id) } }
        settle()
    }
    private fun StatusBarNotification.note(key: String): String? = notification.extras.getString(key)

    /** A newer version waits. The tap leads to its button. */
    fun available() {
        // Android asks its own question only over an app that is open, so this button opens Fetch.
        val update = to("update", HomeActivity.EXTRA_UPDATE to true)
        val later = PendingIntent.getBroadcast(context, UPDATE.hashCode(), Intent(context, NotificationActionReceiver::class.java).setAction(ACTION_NEXT_TIME), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(context, CHANNEL_OTHER).setSmallIcon(R.drawable.ic_stat_fetch).setContentTitle(UPDATE_READY)
            .setContentIntent(openApp(null)).setAutoCancel(true)
            // Wiping it away is "Next time" too.
            .setDeleteIntent(later)
            .addAction(R.drawable.ic_stat_fetch, "Update", update)
            .addAction(R.drawable.ic_stat_fetch, UPDATE_LATER, later)
        post(UPDATE, 0, OTHERS, n)
    }

    /** Whoever opens the app needs neither the question nor the word that it is done. */
    fun cancelUpdate() { manager.cancel(UPDATE, 0); manager.cancel(UPDATED, 0); settle() }

    fun updated(version: String) {
        cancelUpdate()
        val n = NotificationCompat.Builder(context, CHANNEL_OTHER).setSmallIcon(R.drawable.ic_stat_fetch).setContentTitle("Fetch $version is installed")
            .setContentText("Tap to open it").setContentIntent(openApp(null)).setAutoCancel(true)
        post(UPDATED, 0, OTHERS, n)
    }

    /** Something we said we would come to. [secret]: notifications may not say what. */
    fun event(e: PlannedEvent, now: Long, secret: Boolean) {
        val min = ((e.event.at - now + 30_000) / 60_000).toInt()
        val starts = when { min > 1 -> "Starts in $min min"; min >= -1 -> "Starts now"; else -> "Has started" }
        val n = NotificationCompat.Builder(context, CHANNEL_REMINDERS)
            .setSmallIcon(R.drawable.ic_stat_fetch)
            .setContentTitle(if (secret) "An event" else e.event.title)
            .setContentText(if (secret || e.event.place.isBlank()) starts else "$starts · ${e.event.place}")
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setContentIntent(to("event:${e.messageId}", HomeActivity.EXTRA_CONVERSATION to e.conversationId, HomeActivity.EXTRA_THREAD to e.threadRoot, HomeActivity.EXTRA_AT to e.messageId))
            .addExtras(bundleOf(CHAT to e.conversationId))
            .setAutoCancel(true)
        post(EVENT, e.messageId.hashCode(), OTHERS, n)
    }

    override fun joinRequest(serverId: String, serverName: String, name: String) =
        server(serverId, ("join" + serverId + name).hashCode(), "$name wants to join", serverName)

    override fun serverNews(serverId: String, title: String, text: String) = server(serverId, ("news$serverId").hashCode(), title, text)

    private fun server(serverId: String, id: Int, title: String, text: String) {
        val n = NotificationCompat.Builder(context, CHANNEL_OTHER)
            .setSmallIcon(R.drawable.ic_stat_fetch)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(to("server:$serverId", HomeActivity.EXTRA_SERVER to serverId))
            .setAutoCancel(true)
        post(serverId, id, OTHERS, n)
    }

    override fun story(id: String, title: String, text: String, heart: Boolean) {
        val open = to("story:$id:$heart", HomeActivity.EXTRA_STORY to id, HomeActivity.EXTRA_HEARTS to heart)
        val n = NotificationCompat.Builder(context, CHANNEL_OTHER).setSmallIcon(R.drawable.ic_stat_fetch).setContentTitle(title)
            .setContentText(text).setContentIntent(open).addExtras(bundleOf(ABOUT to "$id:$heart")).setAutoCancel(true)
        // A heart must not push a comment away.
        post(STORY, (id + title).hashCode(), OTHERS, n)
    }

    override fun cancelStory(id: String, hearts: Boolean) = clear { it.tag == STORY && it.note(ABOUT) == "$id:$hearts" }

    override fun cancelServer(serverId: String) {
        clear { it.tag == serverId }
    }

    fun openApp(conversationId: String?): PendingIntent = if (conversationId == null) to("app") else to("chat:$conversationId", HomeActivity.EXTRA_CONVERSATION to conversationId)

    override fun message(conversationId: String, title: String, text: String, avatar: ByteArray?, thread: String?) {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        val lines = synchronized(history) {
            history.getOrPut(conversationId) { mutableListOf() }.apply {
                add(Line(text, System.currentTimeMillis(), thread))
                while (size > 6) removeAt(0)
            }.toList()
        }
        // After a restart of the app the one still on show knows how many there were.
        val shown = runCatching { manager.activeNotifications.firstOrNull { it.tag == null && it.id == conversationId.hashCode() }?.notification?.number }.getOrNull() ?: 0
        val count = synchronized(history) { (maxOf(counts[conversationId] ?: 0, shown) + 1).also { counts[conversationId] = it } }
        val icon = avatar?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() }?.let { IconCompat.createWithBitmap(circle(it)) }
        val sender = Person.Builder().setName(title).setIcon(icon).setKey(conversationId).build()
        val me = Person.Builder().setName("You").build()
        val style = NotificationCompat.MessagingStyle(me)
        lines.forEach { style.addMessage(it.text, it.at, sender) }
        // Straight into the thread only if nothing else waits in the chat.
        val under = thread?.takeIf { count == lines.size && lines.all { l -> l.thread == it } }

        val reply = NotificationCompat.Action.Builder(
            R.drawable.ic_stat_fetch, "Reply",
            PendingIntent.getBroadcast(
                context, conversationId.hashCode(),
                Intent(context, NotificationActionReceiver::class.java).setAction(ACTION_REPLY).putExtra(HomeActivity.EXTRA_CONVERSATION, conversationId),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        ).addRemoteInput(RemoteInput.Builder(KEY_REPLY).setLabel("Reply").build()).setAllowGeneratedReplies(false).build()
        val read = NotificationCompat.Action.Builder(
            R.drawable.ic_stat_fetch, "Mark read",
            PendingIntent.getBroadcast(
                context, conversationId.hashCode() + 1,
                Intent(context, NotificationActionReceiver::class.java).setAction(ACTION_READ).putExtra(HomeActivity.EXTRA_CONVERSATION, conversationId),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        ).build()

        val n = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_stat_fetch)
            .setStyle(style)
            .setColor(0xFFEDEDED.toInt())
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(context, CHANNEL_MESSAGES).setSmallIcon(R.drawable.ic_stat_fetch).setContentTitle("Fetch").setContentText("New message").build(),
            )
            .setContentIntent(to("messages:$conversationId", HomeActivity.EXTRA_CONVERSATION to conversationId, HomeActivity.EXTRA_THREAD to under))
            .setAutoCancel(true)
            .addAction(reply)
            .addAction(read)
            .addExtras(bundleOf(CHAT to conversationId))
            .setNumber(count)
        post(null, conversationId.hashCode(), CHATS, n)
    }

    override fun contactRequest(contactId: String, name: String) {
        val n = NotificationCompat.Builder(context, CHANNEL_OTHER)
            .setSmallIcon(R.drawable.ic_stat_fetch)
            .setContentTitle("Contact request")
            .setContentText("$name wants to connect")
            .setContentIntent(to("requests", HomeActivity.EXTRA_REQUESTS to true))
            .addExtras(bundleOf(CONTACT to contactId))
            .setAutoCancel(true)
        post(null, contactId.hashCode(), OTHERS, n)
    }

    override fun cancel(conversationId: String) {
        messagesGone(conversationId)
        clear { it.tag == EVENT && it.note(CHAT) == conversationId }
    }

    private fun messagesGone(conversationId: String) {
        synchronized(history) { history.remove(conversationId); counts.remove(conversationId) }
        manager.cancel(conversationId.hashCode())
        manager.cancel(CallPresenter.MISSED, conversationId.hashCode())
        settle()
    }

    /** The list of calls has been looked at. */
    fun cancelMissed() = clear { it.tag == CallPresenter.MISSED }

    /** Takes away requests that were answered, here or on a computer. [open]: those that still wait. */
    fun tidyRequests(open: Set<String>) = clear { n -> n.note(CONTACT)?.let { it !in open } == true }

    /** Takes away messages that no longer wait: deleted, run out, or read somewhere else. */
    suspend fun tidy(waits: suspend (String) -> Boolean) {
        val shown = runCatching { manager.activeNotifications.toList() }.getOrNull().orEmpty()
        shown.filter { it.tag == null && it.notification.channelId == CHANNEL_MESSAGES }.mapNotNull { it.note(CHAT) ?: it.notification.group }.distinct()
            .forEach { if (!waits(it)) messagesGone(it) }
    }

    internal fun circle(src: Bitmap): Bitmap {
        val size = minOf(src.width, src.height, 192)
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val path = Path().apply { addOval(RectF(0f, 0f, size.toFloat(), size.toFloat()), Path.Direction.CW) }
        c.clipPath(path)
        c.drawBitmap(Bitmap.createScaledBitmap(src, size, size, true), 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    companion object {
        private const val UPDATE = "update"
        private const val UPDATED = "updated"
        private const val STORY = "story"
        private const val EVENT = "event"
        /** Android puts them together on its own from here on. */
        private val PILES = Build.VERSION.SDK_INT >= 36
        private const val PILE = "pile"
        const val CHATS = "chats"
        const val OTHERS = "others"
        /** Noted on a notification: what it is about, to find it again. */
        private const val CHAT = "fetch.chat"
        private const val CONTACT = "fetch.contact"
        private const val ABOUT = "fetch.about"
        /** Up to 1.5.0. It put a number on the icon. */
        private const val OLD_REQUESTS = "requests"
        const val CHANNEL_MESSAGES = "messages"
        const val CHANNEL_OTHER = "other"
        const val CHANNEL_REMINDERS = "reminders"
        const val CHANNEL_SERVICE = "service"
        const val CHANNEL_CALLS = "calls"
        const val CHANNEL_IN_CALL = "in_call"
        const val ACTION_REPLY = "com.fetch.app.REPLY"
        const val ACTION_READ = "com.fetch.app.READ"
        const val ACTION_NEXT_TIME = "com.fetch.app.NEXT_TIME"
        const val KEY_REPLY = "reply"
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class AppModule {
    @Binds abstract fun notifier(impl: AndroidNotifier): Notifier
}

/** Inline reply and mark-as-read straight from the notification. */
@AndroidEntryPoint
class NotificationActionReceiver : BroadcastReceiver() {
    @Inject lateinit var engine: MessagingEngine
    @Inject lateinit var notifier: AndroidNotifier
    @Inject lateinit var updates: UpdateRepository

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == AndroidNotifier.ACTION_NEXT_TIME) { updates.askLater(); notifier.cancelUpdate(); return }
        val id = intent.getStringExtra(HomeActivity.EXTRA_CONVERSATION) ?: return
        val pending = goAsync()
        scope.launch {
            try {
                engine.start()
                when (intent.action) {
                    AndroidNotifier.ACTION_REPLY -> {
                        val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(AndroidNotifier.KEY_REPLY)?.toString()
                        if (!text.isNullOrBlank()) engine.sendText(id, text)
                        engine.markRead(id)
                    }
                    AndroidNotifier.ACTION_READ -> engine.markRead(id)
                }
                notifier.cancel(id)
            } catch (_: Exception) {
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
