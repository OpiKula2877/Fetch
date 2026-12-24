package com.fetch.feature.home

import android.content.Context
import androidx.compose.runtime.Composable

/** Windows doesn't put apps to sleep. */
@Composable
internal fun BatteryCard(onDismiss: () -> Unit) = Unit

internal fun putToSleep(context: Context) = false
