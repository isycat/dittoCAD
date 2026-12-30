package dittocad.kernel.blend

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Heals
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.heldOn
import dittocad.kernel.topology.over
import kotlin.concurrent.Volatile

/** This with the inside corner [edge] filled under its ball as far as its hollow goes ([hollowAt]); null where not sound so. */
internal fun Body.hollowFilled(edge: Edge, section: Section.Round, name: String, asked: Tolerance): Body? {
    val sides = facesOn(edge)
    if (edge.isClosed || sides.size != 2 || !meetInside(edge, sides.first(), asked)) return null
    val tolerance = asked.over(this)
    return outcomeOf {
        val uses = sides.map { face -> face to face.loops.flatMap(Loop::coedges).first { it.edge === edge } }
        val ball = RollingBall(edge, uses, section, name, tolerance, pastEnds = section.radius)
        hollowAt(edge, asked, tolerance)?.let { hollow ->
            CarriedCut(this, emptySet(), ball, name, tolerance, CarriedCut.Mode.FILLING).filledWithin(this, hollow)
        }
    }.orNull()?.takeIf {
        !it.showsCutter(this, name) && it.keepsOtherPieces(this, listOf(edge), asked) &&
            BodyCheck.wholeSince(it, listOf(this), asked.heldOn(this))
    }
}

/** What the hollow [edge] lies in holds, up to the faces round it run on over it; null where those do not close it. */
internal fun Body.hollowAt(edge: Edge, asked: Tolerance, tolerance: Tolerance): Body? {
    BlendWork.closedOff()
    val walls = insideWallCluster(edge, tolerance)
    if (walls.size == faces.size) return null
    return Heals.closedOver(this, walls.mapTo(LinkedHashSet()) { it.name }, asked)
        ?.let { Booleans.subtract(it, this, tolerance).orFail() }
        ?.takeUnless { it.isEmpty }
}

private fun Body.insideWallCluster(edge: Edge, tolerance: Tolerance): Set<Face> {
    val walls = facesOn(edge).toCollection(LinkedHashSet())
    val queue = ArrayDeque(walls)
    val checked = LinkedHashSet<Edge>()
    while (queue.isNotEmpty()) {
        val wall = queue.removeFirst()
        wall.edges.asSequence()
            .filter { checked.add(it) && meetInside(it, wall, tolerance) }
            .flatMap { facesOn(it).asSequence() }
            .filter(walls::add)
            .forEach(queue::addLast)
    }
    return walls
}

/** Whether [face] and the one across its edge [between] meet in an inside corner at the edge's middle. */
private fun Body.meetInside(between: Edge, face: Face, tolerance: Tolerance): Boolean {
    HollowWork.edgeChecks++
    val other = facesOn(between).firstOrNull { it !== face } ?: return false
    val forward = usesOf[between]?.firstOrNull { it.first === face }?.second?.forward ?: return false
    val at = between.midpoint
    val along = between.curve.derivative((between.start + between.end) / 2.0).normalized() * (if (forward) 1.0 else -1.0)
    return ((face.normalAt(at) cross along) dot other.normalAt(at)) > tolerance.angular
}

/** Counted work in [hollowAt] and [HollowBevel], deterministic on every machine. */
internal object HollowWork {
    @Volatile
    var edgeChecks = 0L

    @Volatile
    var probes = 0L
}
