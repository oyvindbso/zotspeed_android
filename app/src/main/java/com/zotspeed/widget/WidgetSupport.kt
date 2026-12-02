package com.zotspeed.widget

import android.app.ActivityOptions
import android.content.Context
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Bundle
import com.zotspeed.data.ThemeMode

/** Colours for widgets, matching the app's reading themes. */
data class WidgetColors(val background: Int, val foreground: Int) {
    /** Foreground at 60% opacity, for secondary text. */
    val dim: Int get() = (foreground and 0x00FFFFFF) or 0x99000000.toInt()
    val chip: Int get() = (foreground and 0x00FFFFFF) or 0x22000000
}

object WidgetSupport {
    /** Display id of the Flex Window, per Samsung's guide (main screen = 0). */
    const val COVER_DISPLAY_ID = 1

    fun colors(context: Context, theme: ThemeMode): WidgetColors {
        val night = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val light = WidgetColors(0xFFFDFDFC.toInt(), 0xFF1A1C1E.toInt())
        val dark = WidgetColors(0xFF16181B.toInt(), 0xFFE3E3E3.toInt())
        return when (theme) {
            ThemeMode.LIGHT -> light
            ThemeMode.SEPIA -> WidgetColors(0xFFF4ECD8.toInt(), 0xFF3B2F22.toInt())
            ThemeMode.DARK -> dark
            ThemeMode.BLACK -> WidgetColors(0xFF000000.toInt(), 0xFFDADADA.toInt())
            ThemeMode.SYSTEM -> if (night) dark else light
        }
    }

    /** Launch options that open the app on the cover screen, when there is one. */
    fun coverLaunchOptions(context: Context): Bundle? {
        val hasCover = context.getSystemService(DisplayManager::class.java)?.getDisplay(COVER_DISPLAY_ID) != null
        return if (hasCover) ActivityOptions.makeBasic().setLaunchDisplayId(COVER_DISPLAY_ID).toBundle() else null
    }
}
