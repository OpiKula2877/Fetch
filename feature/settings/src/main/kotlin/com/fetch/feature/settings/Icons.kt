package com.fetch.feature.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.fetch.core.designsystem.AppIcon
import com.fetch.core.designsystem.Fetch

/** Which icon Fetch has among other apps. */
@Composable
internal fun Icons() {
    val c = Fetch.colors
    val context = LocalContext.current
    var now by remember { mutableStateOf(AppIcon.current(context)) }
    Group("app icon") {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            AppIcon.entries.chunked(3).forEach { row ->
                Row(Modifier.fillMaxWidth()) {
                    row.forEach { i ->
                        Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable { AppIcon.use(context, i); now = i }.padding(vertical = 4.dp).semantics { contentDescription = "Icon ${i.label}" + if (now == i) ", in use" else "" }, horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.border(1.5.dp, if (now == i) c.text else Color.Transparent, RoundedCornerShape(21.dp)).padding(4.dp).size(58.dp).clip(RoundedCornerShape(17.dp)).border(0.5.dp, c.stroke, RoundedCornerShape(17.dp)), contentAlignment = Alignment.Center) {
                                // Launchers show the middle two thirds of an icon.
                                Image(painterResource(i.back), null, Modifier.requiredSize(87.dp))
                                Image(painterResource(i.front), null, Modifier.requiredSize(87.dp))
                            }
                            Text(i.label, style = Fetch.type.label, color = if (now == i) c.text else c.textMuted, modifier = Modifier.padding(top = 5.dp))
                        }
                    }
                }
            }
        }
    }
    Note("Your launcher may need a moment, and may move the icon.")
}
