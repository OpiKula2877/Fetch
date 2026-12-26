package com.fetch.feature.conversation

import android.net.Uri
import androidx.compose.foundation.border
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import com.fetch.core.designsystem.Fetch
import java.awt.Image
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.image.BufferedImage
import java.io.File
import java.net.URI
import javax.imageio.ImageIO

/** Enter sends, Shift+Enter starts a new line, Tab takes the first suggestion, Ctrl+V also takes pictures and files. */
internal fun Modifier.deskKeys(onSend: () -> Unit, onTab: () -> Boolean, onFile: (Uri) -> Unit): Modifier = onPreviewKeyEvent { e ->
    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
    when {
        (e.key == Key.Enter || e.key == Key.NumPadEnter) && !e.isShiftPressed -> { onSend(); true }
        e.key == Key.Tab && !e.isShiftPressed -> onTab()
        e.key == Key.V && e.isCtrlPressed -> { val files = pasted(); files.forEach(onFile); files.isNotEmpty() }
        else -> false
    }
}

/** Copied files, or a copied picture written into a file. Nothing when the clipboard holds a text. */
private fun pasted(): List<Uri> = runCatching {
    val board = Toolkit.getDefaultToolkit().systemClipboard
    when {
        board.isDataFlavorAvailable(DataFlavor.stringFlavor) -> emptyList()
        board.isDataFlavorAvailable(DataFlavor.javaFileListFlavor) -> (board.getData(DataFlavor.javaFileListFlavor) as List<*>).filterIsInstance<File>().filter { it.isFile }.take(SnapTray.MOST).map(Uri::fromFile)
        board.isDataFlavorAvailable(DataFlavor.imageFlavor) -> {
            val picture = board.getData(DataFlavor.imageFlavor) as Image
            val copy = BufferedImage(picture.getWidth(null), picture.getHeight(null), BufferedImage.TYPE_INT_RGB)
            copy.createGraphics().run { drawImage(picture, 0, 0, null); dispose() }
            val file = File.createTempFile("pasted", ".png").apply { deleteOnExit() }
            ImageIO.write(copy, "png", file)
            listOf(Uri.fromFile(file))
        }
        else -> emptyList()
    }
}.getOrDefault(emptyList())

/** Files dropped anywhere on the chat go into it. */
@OptIn(ExperimentalComposeUiApi::class)
internal fun Modifier.takesFiles(onFile: (Uri) -> Unit): Modifier = composed {
    val latest by rememberUpdatedState(onFile)
    var over by remember { mutableStateOf(false) }
    val target = remember {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) { over = true }
            override fun onExited(event: DragAndDropEvent) { over = false }
            override fun onEnded(event: DragAndDropEvent) { over = false }
            override fun onDrop(event: DragAndDropEvent): Boolean {
                over = false
                val files = (event.dragData() as? DragData.FilesList)?.readFiles().orEmpty().map { File(URI(it)) }.filter { it.isFile }.take(SnapTray.MOST)
                files.forEach { latest(Uri.fromFile(it)) }
                return files.isNotEmpty()
            }
        }
    }
    dragAndDropTarget({ it.dragData() is DragData.FilesList }, target).then(if (over) Modifier.border(1.5.dp, Fetch.colors.accent, RoundedCornerShape(10.dp)) else Modifier)
}
