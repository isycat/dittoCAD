package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AdsClick
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.MenuItem
import com.isycat.compose.ditto.PropertyRow
import com.isycat.compose.ditto.SegmentedChoice
import com.isycat.compose.ditto.Choice as Option
import com.isycat.compose.ditto.Option as Listed
import com.isycat.compose.ditto.SelectField as SharedSelectField

/** One of a few [options], side by side after its [label], the chosen one lit; from a list where their names would be cut. */
@Composable
fun <T> Choice(
    label: String,
    options: List<T>,
    chosen: T,
    name: (T) -> String,
    icon: ((T) -> ImageVector)? = null,
    colour: (T) -> Color = { Color.Unspecified },
    onChoose: (T) -> Unit,
) = PropertyRow(label) {
    val measurer = rememberTextMeasurer()
    val style = Ditto.type.label
    val names = options.map(name)
    var room by remember { mutableIntStateOf(Int.MAX_VALUE) }
    val needed = remember(names, icon == null, style) {
        if (icon == null) names.sumOf { measurer.measure(valueText(it), style).size.width } else 0
    }
    val sides = with(LocalDensity.current) { (SEGMENT_SIDES * options.size).roundToPx() }
    Box(Modifier.weight(1f).onSizeChanged { room = it.width }.testTag("$CHOICE:$label")) {
        if (needed + sides > room) {
            SharedSelectField(options.map { Listed(it, name(it)) }, chosen, onChoose, label, Modifier.fillMaxWidth())
        } else {
            val choices = options.map { option ->
                val drawn = icon?.invoke(option)
                Option(option, name(option), drawn, iconOnly = drawn != null, color = colour(option))
            }
            SegmentedChoice(choices, chosen, onChoose, Modifier.fillMaxWidth(), fill = true)
        }
    }
}

// What a segment keeps clear on both sides of its name.
private val SEGMENT_SIDES = 14.dp

/** Marks each row of a few options, by its label. */
const val CHOICE = "choice"

/**
 * One of [options] from a list, after its [label]: where they are many, or their names long. Where it also takes a
 * [pick] on the model, that is the list's last row, and the field says what it waits for while it does.
 */
@Composable
fun <T> ListChoice(
    label: String,
    options: List<T>,
    chosen: T?,
    name: (T) -> String,
    pick: PickOnModel? = null,
    tag: String = "$SELECT_FIELD:$label",
    onChoose: (T) -> Unit,
) = PropertyRow(label) {
    val picking = pick?.takeIf { it.picking }
    SharedSelectField(
        options.map { Listed(it, name(it)) },
        chosen.takeIf { picking == null },
        onChoose,
        label,
        Modifier.weight(1f).testTag(tag),
        placeholder = picking?.waiting.orEmpty(),
        actions = listOfNotNull(pick?.let { MenuItem(it.title, Icons.Outlined.AdsClick) { if (!it.picking) it.toggle() } }),
    )
}

/** Marks a field one of a list is chosen in, after its label. */
const val SELECT_FIELD = "select-field"
