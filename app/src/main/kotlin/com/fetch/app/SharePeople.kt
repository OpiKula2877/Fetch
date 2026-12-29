package com.fetch.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import androidx.core.app.Person
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.fetch.core.data.IdentityRepository
import com.fetch.core.datastore.SettingsStore
import com.fetch.core.designsystem.AppIcon
import com.fetch.core.model.ConversationType
import com.fetch.feature.conversation.Incoming
import com.fetch.feature.conversation.Target
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Tells Android whom one writes to, so that they stand right in the list that opens when something is shared (since
 * Android 10) and under the app's icon. Only names and pictures, which notifications show as well, and nobody at all
 * with an app lock.
 */
@Singleton
class SharePeople @Inject constructor(
    @ApplicationContext private val context: Context,
    private val incoming: Incoming,
    private val identity: IdentityRepository,
    private val settings: SettingsStore,
) {
    private data class Face(val id: String, val name: String, val picture: Int, val icon: AppIcon)
    private var wanted: List<Target>? = null
    /** What Android knows by now. */
    private var told: List<Face>? = null

    suspend fun keep() {
        val open = combine(identity.identity.map { it != null }, settings.settings.map { it.appLockEnabled }) { here, locked -> here && !locked }
        combine(incoming.people, open.distinctUntilChanged()) { all, may -> if (may) all.take(MOST) else emptyList() }.collectLatest { list ->
            // Many changes come at once.
            if (list.isNotEmpty()) delay(800)
            synchronized(this) { wanted = list }
            again()
        }
    }

    /** Also needed when the icon has changed, since the names hang on the entry it belongs to. */
    fun again() = synchronized(this) {
        val list = wanted ?: return
        val icon = AppIcon.current(context)
        val faces = list.map { Face(it.id, it.title, it.avatar.contentHashCode(), icon) }
        if (faces == told) return
        // Android counts how often an app in the background does this. A new order can wait.
        val seen = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        if (!seen && faces.isNotEmpty() && told?.toSet() == faces.toSet()) return
        val done = runCatching {
            if (list.isEmpty()) { ShortcutManagerCompat.removeAllDynamicShortcuts(context); true }
            else ShortcutManagerCompat.setDynamicShortcuts(context, list.take(ShortcutManagerCompat.getMaxShortcutCountPerActivity(context)).mapIndexed { i, t -> shortcut(t, i, icon) })
        }.getOrDefault(false)
        if (done) told = faces
    }

    /** Whoever gets something more often comes first there. */
    fun used(to: List<Target>) = to.forEach { t -> if (told?.any { it.id == t.id } == true) runCatching { ShortcutManagerCompat.reportShortcutUsed(context, t.id) } }

    private fun shortcut(t: Target, rank: Int, icon: AppIcon): ShortcutInfoCompat {
        val name = t.title.ifBlank { "?" }
        val face = IconCompat.createWithAdaptiveBitmap(padded(t))
        return ShortcutInfoCompat.Builder(context, t.id).setShortLabel(name).setRank(rank).setIcon(face)
            .setActivity(ComponentName(context.packageName, icon.entry))
            .setCategories(setOf("com.fetch.share." + icon.entry.substringAfterLast('.')))
            .setPerson(Person.Builder().setName(name).setKey(t.id).setIcon(face).build())
            .setIntent(
                Intent(context, HomeActivity::class.java).setAction(Intent.ACTION_VIEW).setData(Uri.fromParts("fetch", "chat:${t.id}", null))
                    .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(HomeActivity.EXTRA_CONVERSATION, t.id),
            ).build()
    }

    /** Android cuts a third off around the edge. */
    private fun padded(t: Target): Bitmap {
        val out = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
        val inner = SIDE * 2 / 3
        Canvas(out).apply {
            drawColor(BACK)
            drawBitmap(ChatsWidget.face(t.title, t.avatar, t.type == ConversationType.GROUP, inner, BACK), (SIDE - inner) / 2f, (SIDE - inner) / 2f, null)
        }
        return out
    }

    private companion object {
        /** No phone shows more of them. */
        const val MOST = 8
        const val SIDE = 216
        /** Lighter than in the widget: Android's list is as dark as that. */
        const val BACK = 0xFF3C4048.toInt()
    }
}
