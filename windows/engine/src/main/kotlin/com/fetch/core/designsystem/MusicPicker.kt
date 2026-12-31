package com.fetch.core.designsystem

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable

/** Fetch's own window for files, which knows the folder with the music and has a search. */
@Composable
fun rememberMusicPick(onPick: (Uri) -> Unit): () -> Unit {
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) onPick(it) }
    return { pick.launch(arrayOf("audio/*", "video/*", "application/ogg")) }
}
