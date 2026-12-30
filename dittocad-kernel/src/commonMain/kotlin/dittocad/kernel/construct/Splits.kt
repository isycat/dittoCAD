package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.renamed
import kotlin.math.max

/** A body split by a plane: its connected pieces behind the plane, and those in front, on the side its normal points to. */
data class PlaneSplit(val rear: List<Body>, val front: List<Body>)

/** Bodies split apart: by a plane, or into the pieces they are made of. */
object Splits {
    /**
     * [body] split by the unbounded plane through [origin] square to [normal] into its connected pieces on each side, the
     * faces the split makes on the plane named `[name].cut` and every other face keeping its name. The split is exact:
     * the body is intersected with, and has taken from it, a box whose face lies on the plane and which reaches past the
     * body. A body wholly on one side is that side's pieces, as it was.
     */
    fun byPlane(body: Body, origin: Vec3, normal: Vec3, name: String, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<PlaneSplit> =
        outcomeOf {
            if (normal.length <= tolerance.linear) fail(FailureKind.INVALID_INPUT, "a plane to split by needs a direction square to it")
            val front = beyond(origin, normal.normalized(), body, name, tolerance)
            PlaneSplit(
                kernel(Booleans.subtract(body, front, tolerance)).pieces(tolerance),
                kernel(Booleans.intersect(body, front, tolerance)).pieces(tolerance),
            )
        }

    /**
     * A box on the plane through [origin] square to [away], on the side [away] points to, reaching past [body] there and
     * wider than it by [PAST] each way: its face on the plane named `[name].cut`, lying on the plane exactly.
     */
    private fun beyond(origin: Vec3, away: Vec3, body: Body, name: String, tolerance: Tolerance): Body {
        val frame = Frame.fromZ(origin, away)
        val corners = if (body.isEmpty) listOf(Vec3.ZERO) else cornersOf(body.bounds).map(frame::toLocal)
        val (left, right) = corners.minOf { it.x } - PAST to corners.maxOf { it.x } + PAST
        val (near, far) = corners.minOf { it.y } - PAST to corners.maxOf { it.y } + PAST
        val depth = max(corners.maxOf { it.z }, 0.0) + PAST
        val box =
            kernel(Solids.extrude(Profile.rectangle(right - left, far - near, corner = Vec2(left, near)), frame, depth, name, tolerance))
        val onPlane = FaceName("$name.${ExtrusionRoles.BOTTOM}")
        return box.renamed { if (it == onPlane) FaceName("$name.cut") else it }
    }

    private fun cornersOf(box: Aabb): List<Vec3> = listOf(box.minX, box.maxX).flatMap { x ->
        listOf(box.minY, box.maxY).flatMap { y -> listOf(box.minZ, box.maxZ).map { z -> Vec3(x, y, z) } }
    }

    private fun <T> kernel(outcome: Outcome<T>): T = when (outcome) {
        is Outcome.Done -> outcome.value
        is Outcome.Failed -> throw FailureException(outcome.failure)
    }

    /** How far, in millimetres, the box reaches past the body each way. */
    private const val PAST = 1.0
}

/** Point-in-outer-shell checks run when grouping a body's shells into pieces: work, counted and never timed. */
internal object SplitWork {
    var locateChecks = 0L
}

/**
 * The body's connected pieces: each of its outer shells with the hollows inside it, a hollow being a shell that encloses
 * no volume of its own, held by the smallest outer shell round it. A body of one shell is its own one piece.
 */
fun Body.pieces(tolerance: Tolerance = Tolerance.DEFAULT): List<Body> {
    if (isEmpty) return emptyList()
    val parts = shells.map(::Body)
    if (parts.size == 1) return listOf(this)
    val (outers, hollows) = parts.partition { it.properties.volume > 0.0 }
    return if (hollows.isEmpty() || outers.isEmpty()) outers else groupedPieces(outers, hollows, tolerance)
}

private fun groupedPieces(outers: List<Body>, hollows: List<Body>, tolerance: Tolerance): List<Body> {
    val outerTree = BoxTree(outers.map { it.box })
    val holders = hollows.groupBy { hollow ->
        val on = hollow.faces.first().interiorPoints().first()
        outerTree.holding(on, tolerance.linear)
            .map(outers::get)
            .filter {
                SplitWork.locateChecks++
                it.locate(on, tolerance) == Containment.INSIDE
            }
            .minByOrNull { it.properties.volume }
    }
    return outers.map { outer -> Body(outer.faces + holders[outer].orEmpty().flatMap { it.faces }) }
}
