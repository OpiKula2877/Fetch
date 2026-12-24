package com.fetch.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

/** Whether the phone is saving its battery right now. Decoration stands still then. */
@Composable
fun savesPower(): Boolean {
    val context = LocalContext.current
    val power = remember { context.getSystemService(PowerManager::class.java) }
    var on by remember { mutableStateOf(power.isPowerSaveMode) }
    DisposableEffect(Unit) {
        val heard = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { on = power.isPowerSaveMode } }
        context.registerReceiver(heard, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        onDispose { context.unregisterReceiver(heard) }
    }
    return on
}
