package dittocad.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.ScrollHints
import com.isycat.compose.ditto.middleScroll

/** The room a panel keeps under the last of what it holds, inside what scrolls. */
val PANEL_FOOT = 8.dp

/**
 * A list that scrolls, sized by its rows up to the room it has, with the shared hints of more past its ends; the middle
 * button scrolls it too, and a drag held at an end. Only the rows in view are composed, laid out and drawn, so what it
 * costs goes by the room it has, not by how much it lists. [after] is the room kept after its last row, inside what scrolls.
 */
@Composable
fun HintedLazyColumn(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    after: Dp = 0.dp,
    content: LazyListScope.() -> Unit,
) = ScrollHints(state, Modifier.middleScroll(state)) {
    LazyColumn(modifier.scrollsWhileDragging(state), state, contentPadding = PaddingValues(bottom = after), content = content)
}
