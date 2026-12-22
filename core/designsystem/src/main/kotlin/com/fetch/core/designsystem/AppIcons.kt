package com.fetch.core.designsystem

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.DrawableRes

/**
 * What Fetch looks like among other apps. Each is an entry of its own in the manifest and exactly one is
 * switched on. The first keeps the name 1.0 had, so updating leaves the icon where people put it.
 */
enum class AppIcon(val entry: String, val label: String, @DrawableRes val back: Int, @DrawableRes val front: Int) {
    BUBBLE("com.fetch.app.MainActivity", "Bubble", R.drawable.icon_back_black, R.drawable.icon_line_white),
    SOLID("com.fetch.app.IconSolid", "Solid", R.drawable.icon_back_black, R.drawable.icon_solid),
    PAPER("com.fetch.app.IconPaper", "Paper", R.drawable.icon_back_paper, R.drawable.icon_line_black),
    STEALTH("com.fetch.app.IconStealth", "Stealth", R.drawable.icon_back_black, R.drawable.icon_line_dim),
    ESSENCE("com.fetch.app.IconEssence", "Essence", R.drawable.icon_back_essence, R.drawable.icon_line_white),
    EMBER("com.fetch.app.IconEmber", "Ember", R.drawable.icon_back_ember, R.drawable.icon_line_white);

    private fun name(context: Context) = ComponentName(context.packageName, entry)

    companion object {
        fun current(context: Context): AppIcon = entries.firstOrNull { context.packageManager.getComponentEnabledSetting(it.name(context)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED } ?: BUBBLE

        fun use(context: Context, icon: AppIcon) {
            fun set(i: AppIcon, on: Boolean) = context.packageManager.setComponentEnabledSetting(
                i.name(context), if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP,
            )
            // The new one first: with none on, launchers would think the app is gone.
            set(icon, true)
            entries.filter { it != icon }.forEach { set(it, false) }
        }
    }
}
