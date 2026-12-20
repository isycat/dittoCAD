package dittocad.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.loadImageBitmap
import dittocad.ui.Session

/** Where the app's icon is in the app's resources: the app icon artwork, `branding/icon_2.png`, scaled by the build (`AppIcon.kt`). */
const val APP_ICON_RESOURCE = "/dittocad/$APP_ICON_FILE"

/** The app's icon as Compose draws it. */
fun appIconBitmap(): ImageBitmap {
    val art = checkNotNull(Session::class.java.getResourceAsStream(APP_ICON_RESOURCE)) { "The app's icon is missing from its resources" }
    return art.use(::loadImageBitmap)
}

/** [appIconBitmap] as a painter made once per composition, scaled down through mipmaps so small sizes stay smooth. */
@Composable
fun rememberAppIcon(): Painter = remember { BitmapPainter(appIconBitmap(), filterQuality = FilterQuality.Medium) }
