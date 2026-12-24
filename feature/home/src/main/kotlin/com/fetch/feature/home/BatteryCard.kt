package com.fetch.feature.home

import com.fetch.core.designsystem.plateEdge
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.Panel

@SuppressLint("BatteryLife")
@Composable
internal fun BatteryCard(onDismiss: () -> Unit) {
    val c = Fetch.colors
    val context = LocalContext.current
    Panel(Modifier.padding(horizontal = plateEdge(), vertical = 8.dp)) {
        Column(Modifier.padding(14.dp)) {
            Text("Stay reachable", style = Fetch.type.bodyStrong, color = c.text)
            Spacer(Modifier.height(4.dp))
            Text(
                "Android may pause Fetch to save battery, and messages would wait until you open the app. Let it run in the background.",
                style = Fetch.type.small,
                color = c.textSecondary,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FetchButton("Allow", {
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")))
                    }
                })
                FetchButton("Not now", onDismiss, secondary = true)
            }
        }
    }
}

/** Whether Android may stop Fetch to save power. */
internal fun putToSleep(context: Context): Boolean {
    val power = context.getSystemService(PowerManager::class.java)
    return power != null && !power.isIgnoringBatteryOptimizations(context.packageName)
}
