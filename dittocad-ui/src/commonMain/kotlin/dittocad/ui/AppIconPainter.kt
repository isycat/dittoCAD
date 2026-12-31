package dittocad.ui

import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter

/** The app's [art] as the interface draws it, in its own colours, scaled down through mipmaps so small sizes stay smooth. */
fun appIconPainter(art: ImageBitmap): Painter = BitmapPainter(art, filterQuality = FilterQuality.Medium)
