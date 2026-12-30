package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import com.isycat.compose.ditto.GridLook
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.model.document.PartId
import dittocad.viewport.GroundCircle
import dittocad.viewport.GroundField
import dittocad.viewport.MeshPlacing
import dittocad.viewport.Scene
import dittocad.viewport.SceneBodies
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext
import kotlin.math.hypot

/**
 * The circles on the world's ground that hold the parts a view shows, seen from above: one for each, from the boxes its
 * bodies' meshes have. The other parts' are found again only where the scene draws others of them, so an edit of one part
 * finds only its own.
 */
internal class GroundCircles {
    private var others: Pair<Around, List<GroundCircle>>? = null

    /** Those of [scene]'s parts, [partOf] saying whose a body is and [world] carrying what is drawn into the world. */
    @OptIn(MeshPlacing::class)
    fun of(scene: Scene, world: Transform, partOf: (String) -> PartId): List<GroundCircle> {
        val around = Around(scene.after, scene.aside, scene.afterSeen?.let(world::after) ?: world)
        val theirs = others?.takeIf { it.first.sameAs(around) }?.second ?: around.circles(partOf).also { others = around to it }
        return listOfNotNull(scene.found.box?.let { circleOf(it, world) }) + theirs
    }
}

/** The bodies of the parts round the one drawn first: [bodies] but those [aside], carried into the world by [world]. */
private class Around(private val bodies: SceneBodies, private val aside: IntRange, private val world: Transform) {
    fun sameAs(other: Around) = bodies === other.bodies && aside == other.aside && world == other.world

    fun circles(partOf: (String) -> PartId): List<GroundCircle> = bodies.bodies.asSequence()
        .filterIndexed { at, _ -> at !in aside }
        .mapNotNull { body -> body.box?.let { partOf(body.id) to it } }
        .groupingBy { it.first }
        .fold(null as Aabb?) { all, (_, box) -> all?.union(box) ?: box }
        .values.mapNotNull { box -> box?.let { circleOf(it, world) } }
}

/** The circle that holds [box], carried by [world], seen from above. */
private fun circleOf(box: Aabb, world: Transform): GroundCircle {
    val middle = world.point(box.center)
    val half = box.size / 2.0
    // Its corners seen from above, one of each two that lie opposite each other.
    val radius = SIGNS.maxOf { (y, z) ->
        val corner = world.direction(half.copy(y = half.y * y, z = half.z * z))
        hypot(corner.x, corner.y)
    }
    return GroundCircle(middle.x, middle.y, radius)
}

/**
 * The field the grid of [session]'s view shows in round the parts of [scene]; null until it is first found, or where the
 * grid is not round the parts. One part alone, or nothing, has its field at once; that of several is worked out off
 * the window's thread, the last one showing meanwhile, and only where a part's circle changed: never for the camera.
 */
@Composable
internal fun rememberGridField(session: Session, scene: Scene): State<GroundField?> {
    val field = remember(session) { mutableStateOf<GroundField?>(null) }
    val found = remember(session) { GroundCircles() }
    val shown = remember(session) {
        derivedStateOf { session.view.grid && session.view.gridRoundParts && GridLook.strong(session.view.gridOpacity) > 0f }
    }.value
    val circles = if (shown) {
        found.of(scene, session.viewFrame(), session.view.drawing::partOf).ifEmpty { NOTHING }
    } else {
        null
    }
    val lone = remember(circles) { circles?.singleOrNull()?.let(GroundField::of) }
    val several by rememberUpdatedState(circles?.takeIf { it.size > 1 })
    LaunchedEffect(session) {
        snapshotFlow { several }.conflate().collect { all ->
            field.value = all?.let { withContext(Dispatchers.Default) { GroundField.of(it) } }
            if (all != null) session.view.gridFields++
        }
    }
    return if (lone != null) remember(lone) { mutableStateOf(lone) } else field
}

// The field of a view that shows no part: round the world's origin, as a part this far across there would have it.
private val NOTHING = listOf(GroundCircle(0.0, 0.0, 50.0))

private val SIGNS = listOf(1.0 to 1.0, 1.0 to -1.0, -1.0 to 1.0, -1.0 to -1.0)
