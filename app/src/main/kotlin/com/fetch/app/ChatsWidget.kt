package com.fetch.app

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import com.fetch.core.model.Conversation
import com.fetch.core.model.ConversationType

/**
 * Unread messages and the latest chats on the home screen. Names and words show only where notifications may
 * show them too, and never with an app lock: a widget would walk right around it.
 */
class ChatsWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = refresh(context)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = refresh(context)

    private fun refresh(context: Context) { (context.applicationContext as? FetchApp)?.refreshWidget() }

    companion object {
        private val ROWS = listOf(
            intArrayOf(R.id.row1, R.id.face1, R.id.name1, R.id.line1, R.id.count1), intArrayOf(R.id.row2, R.id.face2, R.id.name2, R.id.line2, R.id.count2),
            intArrayOf(R.id.row3, R.id.face3, R.id.name3, R.id.line3, R.id.count3), intArrayOf(R.id.row4, R.id.face4, R.id.name4, R.id.line4, R.id.count4),
            intArrayOf(R.id.row5, R.id.face5, R.id.name5, R.id.line5, R.id.count5),
        )

        fun placed(context: Context): Boolean = AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, ChatsWidget::class.java)).isNotEmpty()

        /** [chats] is null while names have to stay hidden; [unread] is known either way. */
        fun draw(context: Context, notifier: AndroidNotifier, unread: Int, chats: List<Conversation>?) {
            val manager = AppWidgetManager.getInstance(context)
            manager.getAppWidgetIds(ComponentName(context, ChatsWidget::class.java)).forEach { id ->
                val v = RemoteViews(context.packageName, R.layout.widget)
                v.setTextViewText(R.id.total, if (unread == 0) "all read" else "$unread unread")
                v.setOnClickPendingIntent(R.id.widget, notifier.openApp(null))
                val high = manager.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 200).takeIf { it > 0 } ?: 200
                val fits = ((high - 44) / 46).coerceIn(0, ROWS.size)
                ROWS.forEachIndexed { i, (row, face, name, line, count) ->
                    val c = chats?.getOrNull(i)?.takeIf { i < fits }
                    v.setViewVisibility(row, if (c != null || chats == null && i == 0 && fits > 0) View.VISIBLE else View.GONE)
                    if (c == null) {
                        if (chats != null || i > 0) return@forEachIndexed
                        v.setViewVisibility(face, View.GONE)
                        v.setViewVisibility(count, View.GONE)
                        v.setTextViewText(name, if (unread == 0) "Nothing new" else if (unread == 1) "1 new message" else "$unread new messages")
                        v.setTextViewText(line, "Names stay hidden, as in notifications")
                        return@forEachIndexed
                    }
                    v.setViewVisibility(face, View.VISIBLE)
                    v.setImageViewBitmap(face, face(c.title, c.avatar, c.type == ConversationType.GROUP))
                    v.setTextViewText(name, c.title)
                    v.setTextViewText(line, (if (c.lastMessageMine) "You: " else "") + c.lastMessage.orEmpty())
                    v.setViewVisibility(count, if (c.unread > 0) View.VISIBLE else View.GONE)
                    v.setTextViewText(count, if (c.unread > 99) "99+" else "${c.unread}")
                    v.setOnClickPendingIntent(row, notifier.openApp(c.id))
                }
                runCatching { manager.updateAppWidget(id, v) }
            }
        }

        private operator fun IntArray.component5() = this[4]

        /** A picture of somebody, or the first letters of the name. */
        internal fun face(title: String, avatar: ByteArray?, group: Boolean, side: Int = 96, back: Int = 0xFF1E2024.toInt()): Bitmap {
            val out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { color = back }
            val r = if (group) side * 0.3f else side / 2f
            val picture = avatar?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() }
            if (picture != null) {
                val k = side / minOf(picture.width, picture.height).toFloat()
                p.shader = BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                    setLocalMatrix(Matrix().apply { setScale(k, k); postTranslate((side - picture.width * k) / 2, (side - picture.height * k) / 2) })
                }
            }
            canvas.drawRoundRect(0f, 0f, side.toFloat(), side.toFloat(), r, r, p)
            if (picture == null) {
                p.color = 0xFFC9CBD1.toInt(); p.textSize = side / 3f; p.textAlign = Paint.Align.CENTER
                canvas.drawText(title.filter { it.isLetterOrDigit() }.take(2).uppercase(), side / 2f, side / 2f - (p.ascent() + p.descent()) / 2, p)
            }
            return out
        }
    }
}
