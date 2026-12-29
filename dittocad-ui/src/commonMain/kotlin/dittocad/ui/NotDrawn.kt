package dittocad.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Ditto

/** Why no model is drawn, [title], and what to do about it, [help], in the middle of the viewport. */
@Composable
fun NotDrawn(title: String, help: String, modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 460.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            Text(title, style = Ditto.type.title, textAlign = TextAlign.Center)
            Text(
                help,
                style = Ditto.type.body,
                color = Ditto.colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}
