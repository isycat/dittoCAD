package dittocad.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.loadImageBitmap
import dittocad.art.APP_ICON_FILE
import dittocad.art.WINDOW_ICON_FILE
import dittocad.ui.Session
import dittocad.ui.appIconPainter

/** Borderless app mark in resources (`branding/icon_mark.png`), scaled by the build (`AppIcon.kt`). */
const val APP_ICON_RESOURCE = "/dittocad/$APP_ICON_FILE"

/** Rounded-tile window/taskbar icon in resources (`branding/icon_2.png`), scaled by the build (`AppIcon.kt`). */
const val WINDOW_ICON_RESOURCE = "/dittocad/$WINDOW_ICON_FILE"

/** The app's borderless mark as Compose draws it. */
fun appIconBitmap(): ImageBitmap {
    val art = checkNotNull(Session::class.java.getResourceAsStream(APP_ICON_RESOURCE)) { "The app's icon is missing from its resources" }
    return art.use(::loadImageBitmap)
}

/** The app's rounded-tile window/taskbar icon as Compose draws it. */
fun windowIconBitmap(): ImageBitmap {
    val art = Session::class.java.getResourceAsStream(WINDOW_ICON_RESOURCE) ?: Session::class.java.getResourceAsStream(APP_ICON_RESOURCE)
    return checkNotNull(art) { "The app's window icon is missing from its resources" }.use(::loadImageBitmap)
}

/** [appIconBitmap] as a painter made once per composition. */
@Composable
fun rememberAppIcon(): Painter = remember { appIconPainter(appIconBitmap()) }

/** [windowIconBitmap] as a painter for the OS window/taskbar icon. */
@Composable
fun rememberWindowIcon(): Painter = remember { appIconPainter(windowIconBitmap()) }
