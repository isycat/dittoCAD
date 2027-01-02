package dittocad.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Button
import com.isycat.compose.ditto.ButtonKind
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.IconButton
import dittocad.model.document.SketchConstraint
import dittocad.model.evaluation.SolvedSketch

/** Marks how defined the open sketch is, in its inspector; a click lists what can still move. */
const val SKETCH_FREEDOM = "sketch-freedom"

/** Marks each row of the list of what can still move in a sketch. */
const val FREE_ROW = "free-row"

/** Marks the action that fully defines the open sketch. */
val FULLY_DEFINE: String get() = Language.spoken.fullyDefine()

/** Marks each row of the list of constraints that cannot all hold, or that repeat others. */
const val CONFLICT_ROW = "conflict-row"

/** How defined a sketch is, in words: over-constrained, fully defined, or how many ways it can still move. */
fun freedomText(solved: SolvedSketch): String = when {
    solved.unsettled && solved.conflicting.isNotEmpty() ->
        Language.spoken.doesNotSettleConstraintsCannotBe(solved.conflicting.size)
    solved.conflicting.isNotEmpty() -> Language.spoken.overConstrainedConstraintsCannotAllHold(solved.conflicting.size)
    solved.freedom.count == 0 -> Language.spoken.fullyDefined()
    else -> "${solved.freedom.count} free"
}

/**
 * How defined the open sketch is. Where something can still move, a click opens the list of what can, each named as
 * the Elements panel names it with how it can move, lit in the drawing, with its free ways drawn, while the pointer is
 * on it, picked by a click, added with Shift, and dimensioned or fixed by its own actions; and Fully define dimensions
 * all that is free at once. Over-constrained, a click lists the constraints that cannot all hold, each to delete; a
 * sketch whose constraints repeat others says how many, listed the same way.
 */
@Composable
fun SketchFreedom(session: Session, solved: SolvedSketch, modifier: Modifier = Modifier) {
    // Kept with the sketch: what is picked from the list stands in panels of its own, the list still open.
    val mode = session.view.sketch
    val colors = Ditto.colors
    val free = freeItems(session, solved)
    val sketch = sketchOf(session, mode.feature)
    val troubled = solved.conflicting.ifEmpty { solved.redundant.filterNotTo(mutableSetOf()) { sketch?.rectangleCorner(it) == true } }
    val colour = when {
        solved.conflicting.isNotEmpty() -> colors.error
        free.isEmpty() -> colors.onSurfaceVariant
        else -> WarningColour
    }
    val opens = free.isNotEmpty() || troubled.isNotEmpty()
    val pick = if (opens) Modifier.pointerHoverIcon(PointerIcon.Hand).pointerTarget().clickable { mode.listingFreedom = true } else Modifier
    val close = {
        mode.hovered = null
        mode.showingFreedom = false
        mode.listingFreedom = false
    }
    val feature = mode.feature
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).testTag(SKETCH_FREEDOM).then(pick)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(FREEDOM_RING).border(2.dp, colour, CircleShape))
                Column {
                    Text(freedomText(solved), style = Ditto.type.body)
                    if (solved.conflicting.isEmpty() && troubled.isNotEmpty()) Caption(repeatsText(troubled.size))
                }
            }
            when {
                !mode.listingFreedom -> Unit
                troubled.isNotEmpty() && (solved.conflicting.isNotEmpty() || free.isEmpty()) ->
                    ConflictList(session, solved, troubled, close)
                free.isNotEmpty() -> {
                    SideEffect { mode.showingFreedom = true }
                    FreeList(session, solved, free, close)
                }
            }
        }
        if (free.isNotEmpty() && solved.conflicting.isEmpty() && feature != null) {
            Button(FULLY_DEFINE, {
                session.fullyDefine(feature)
            }, icon = Icons.Outlined.Straighten, tip = Language.spoken.dimensionEveryFreePointFromThe())
        }
    }
}

// How wide the lists of what is free and of what conflicts are.
private val FREEDOM_LIST = 340.dp

// The ring before how defined the sketch is, in its state's colour.
private val FREEDOM_RING = 10.dp

/** How many constraints repeat what the others already hold, in words. */
fun repeatsText(count: Int): String = if (count ==
    1
) {
    Language.spoken.t1ConstraintRepeatsOthers2()
} else {
    Language.spoken.constraintsRepeatOthers(count)
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun FreeList(session: Session, solved: SolvedSketch, free: List<SketchItem>, close: () -> Unit) {
    val mode = session.view.sketch
    val feature = mode.feature ?: return
    val sketch = sketchOf(session, feature) ?: return
    val names = SketchNames(sketch, solved)
    OpenPopover(close, Modifier.width(FREEDOM_LIST)) {
        free.forEach { item ->
            val (name, how) = when (item) {
                is SketchItem.Point -> names.point(item.id) to solved.freedom.motions[item.id]?.let(::motionText)
                is SketchItem.Curve -> names.curve(item.id) to
                    (if (item.id in solved.freedom.curves) Language.spoken.itsRadiusCanChange() else Language.spoken.movesWithItsPoints())
                is SketchItem.Constraint, is SketchItem.Region, is SketchItem.Text -> return@forEach
            }
            val fix: ((dittocad.model.document.SketchDefinition) -> dittocad.model.document.SketchDefinition)? = when (item) {
                is SketchItem.Point -> { s -> dimensionedPoint(s, solved, item.id) }
                is SketchItem.Curve -> if (item.id in solved.freedom.curves) { s -> dimensionedRadius(s, solved, item.id) } else null
                else -> null
            }
            Row(
                Modifier.fillMaxWidth().testTag(FREE_ROW).padding(vertical = 4.dp)
                    .pointerPresses(item) { step ->
                        when (step.kind) {
                            StepKind.ENTER -> mode.hovered = item
                            StepKind.EXIT -> if (mode.hovered == item) mode.hovered = null
                            // A press anywhere on the row but its actions, which take their own, picks what it names.
                            StepKind.PRESS -> if (!step.consumed) mode.pick(item, adding = step.keyboardModifiers.addsToSelection)
                            else -> Unit
                        }
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(name, style = Ditto.type.body)
                    how?.let { Caption(it) }
                }
                fix?.let { change ->
                    Button(Language.spoken.dimension(), { session.editSketch(feature, change) }, kind = ButtonKind.Text)
                }
                if (item is SketchItem.Point) {
                    Button(
                        Language.spoken.fix(),
                        {
                            session.editSketch(feature) { it.constrained(SketchConstraint.Fixed(item.id)) }
                        },
                        kind = ButtonKind.Text,
                    )
                }
            }
        }
    }
}

/** The constraints [listed], by index, that cannot all hold, or repeat others: each lit while the pointer is on it, to delete. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ConflictList(session: Session, solved: SolvedSketch, listed: Collection<Int>, close: () -> Unit) {
    val mode = session.view.sketch
    val feature = mode.feature ?: return
    val sketch = sketchOf(session, feature) ?: return
    val names = SketchNames(sketch, solved)
    OpenPopover(close, Modifier.width(FREEDOM_LIST)) {
        Caption(
            if (solved.unsettled) {
                Language.spoken.dragTheirPointsNearerWhereThese()
            } else if (solved.conflicting.isNotEmpty()) {
                Language.spoken.deleteOneOfTheseOrChange()
            } else {
                Language.spoken.theseHoldAlreadyDeletingOneChanges()
            },
            Modifier.padding(vertical = 4.dp),
        )
        listed.sorted().forEach { index ->
            val constraint = sketch.constraints.getOrNull(index) ?: return@forEach
            val item = SketchItem.Constraint(index)
            Row(
                Modifier.fillMaxWidth().testTag(CONFLICT_ROW).padding(vertical = 4.dp)
                    .pointerPresses(item) { step ->
                        when (step.kind) {
                            StepKind.ENTER -> mode.hovered = item
                            StepKind.EXIT -> if (mode.hovered == item) mode.hovered = null
                            else -> Unit
                        }
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${index + 1}. ${names.constraint(constraint)}",
                    style = Ditto.type.body,
                    modifier = Modifier.weight(1f).pointerPresses(item) { step ->
                        if (step.kind ==
                            StepKind.PRESS
                        ) {
                            mode.pick(item, adding = false)
                        }
                    },
                )
                IconButton(
                    Icons.Outlined.Delete,
                    DELETE_TITLE,
                    {
                        mode.hovered = null
                        session.withoutConstraint(feature, index)
                    },
                )
            }
        }
    }
}

/** What can still move in the open sketch: its free points and the curves that move with them. */
fun freeItems(session: Session, solved: SolvedSketch): List<SketchItem> {
    val sketch = sketchOf(session, session.view.sketch.feature) ?: return emptyList()
    return solved.freedom.points.map { SketchItem.Point(it) } +
        sketch.curves.filter { curveIsFree(it, solved) }.map { SketchItem.Curve(it.id) }
}
