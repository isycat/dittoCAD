package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.carriedBody
import kotlin.math.abs

/**
 * A step a face has moved past: the [walls] that ran from its loop [rim] to a [floor], as a counterbore's from a plate's
 * top down to its floor, or a boss's up to its top, where the floor faces as the face does and the step [stands]; or as
 * a short bore's from a countersink widened past it down to the plate's bottom, where the floor meets the face at an
 * angle, the walls go and the face now ends on it.
 */
internal class PassedStep(val face: Face, val rim: Loop, val walls: Set<Face>, val floor: Face, val floorRim: Loop, val stands: Boolean) {
    /** The edges its walls meet each other along, from its rim to its floor. */
    val between: Set<Edge> = (rim.coedges + floorRim.coedges).map { it.edge }.toSet().let { ends ->
        walls.flatMap { it.edges }.filter { it !in ends }.toSet()
    }
}

/**
 * [body] with each of [steps] passed. A flat floor that faces as the face that moved past it does stands where it was, a
 * plate's counterbore's above its top pushed below it, a boss's top sunk in the top pulled above it: the walls between
 * the two run the other way now, so they are turned over, and the edges between them with them. Where the face's moved
 * surface crosses the floor instead, the walls are taken out and the face has the floor's loop round them, the two now
 * meeting along it: a countersink widened past its bore goes on through to the plate's bottom. The faces keep their
 * names. The edges of the loop the two now share, [made], are now the moved face's, on no curve yet: where the two meet
 * is found for them, which is all a [Resurfacing] asks before it places them on the moved surfaces.
 * Walls that meet each other along a curve are not turned over: refused as [refusal].
 */
internal class StepsPassed(private val body: Body, private val steps: List<PassedStep>, private val refusal: String) {
    private val crossed = steps.filterNot { it.stands }
    private val turned = steps.filter { it.stands }

    val made: Set<Edge> = crossed.flatMap { step -> step.floorRim.coedges.map { it.edge } }.toSet()

    /** The edges that run from each step standing's rim to its floor, each running the other way. */
    private val back: Map<Edge, Edge> = turned.flatMap { it.between }.associateWith { edge ->
        val along = edge.curve as? Line ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, refusal, listOf(edge.midpoint))
        Edge(Line(edge.startVertex.position, -along.direction), 0.0, edge.end - edge.start, edge.startVertex, edge.endVertex)
    }

    /** [wall] of a step that stands, turned over. */
    private fun over(wall: Face): Face = Face(
        wall.surface,
        !wall.forward,
        wall.loops.map { loop -> Loop(loop.coedges.map { use -> back[use.edge]?.let { Coedge(it, use.forward) } ?: use }) },
        wall.name,
        wall.origins,
    )

    fun result(): Body {
        val gone = crossed.flatMapTo(LinkedHashSet()) { it.walls }
        val over = turned.flatMapTo(LinkedHashSet()) { it.walls }
        val rims = crossed.groupBy { it.face }
        val replaced = LinkedHashMap<Face, List<Face>>(gone.size + over.size + rims.size)
        gone.forEach { replaced[it] = emptyList() }
        over.forEach { if (it !in gone) replaced[it] = listOf(over(it)) }
        rims.forEach { (face, passed) ->
            if (face !in gone && face !in over) {
                val left = face.loops.filterNot { loop -> passed.any { it.rim === loop } }
                replaced[face] = listOf(
                    Face(face.surface, face.forward, left + passed.map { it.floorRim.reversed() }, face.name, face.origins),
                )
            }
        }
        return carriedBody(body, replaced, emptyList())
    }

    companion object {
        /**
         * The steps [moving] faces shifted onto [moved] have passed: each loop whose every edge is shared with
         * a face that stays, those faces, its walls, meeting each other, the loop, and one face more that stays, its
         * floor, along one loop of the floor's, every corner of that loop lying on the other side of the face's moved
         * surface from where it lay. A flat floor facing as a flat face does is a step that stands, where the face lies
         * all round it; where the walls run round the face instead, as an engraved letter's round its floor, the face
         * goes on past the one they rose to, which is no step of its. A floor the face's moved surface meets at an angle
         * round that loop is one whose walls go. A floor the moved face only reaches, lying on it, is no step passed yet;
         * one it neither meets nor faces as, as a plate's bottom its top is pushed past, is the body turned inside out,
         * not a step.
         */
        fun of(
            moving: List<Face>,
            facesOf: Map<Edge, List<Face>>,
            moved: (Face) -> Surface,
            stays: (Face) -> Boolean,
            tolerance: Tolerance,
        ) = Finder(facesOf, moved, stays, tolerance).let { finder ->
            MoveWork.movingFacesAsked += moving.size
            moving.flatMap { face -> face.loops.mapNotNull { finder.passedAt(face, it) } }
        }
    }

    private class Finder(
        private val facesOf: Map<Edge, List<Face>>,
        private val moved: (Face) -> Surface,
        private val stays: (Face) -> Boolean,
        private val tolerance: Tolerance,
    ) {
        /** The step [rim], a loop of [face], runs round, where [face] has moved past its floor. */
        fun passedAt(face: Face, rim: Loop): PassedStep? {
            val rimEdges = rim.coedges.map { it.edge }.toSet()
            val walls = rimEdges.flatMap { edge -> facesOf.getValue(edge).filter { it !== face } }.toSet()
                .takeIf { it.isNotEmpty() && it.all(stays) && face !in it } ?: return null
            val beyond = walls.flatMap { wall -> wall.edges.filter { it !in rimEdges } }
                .flatMap { edge -> facesOf.getValue(edge).filter { it !in walls }.map { edge to it } }
            val floorEdges = beyond.map { it.first }.toSet()
            val floor = beyond.map { it.second }.distinct().singleOrNull()?.takeIf { it !== face && stays(it) } ?: return null
            val stands = face.surface is Plane && floor.surface is Plane && facesAlike(floor, face) && !outlines(rim, face)
            return floor.loops.singleOrNull { loop -> loop.coedges.all { it.edge in floorEdges } }
                ?.takeIf { it.coedges.size == floorEdges.size && passed(face, it) }
                ?.takeIf { if (stands) runsTo(floor, rim) else meetsAcross(face, floor, it) }
                ?.let { PassedStep(face, rim, walls, floor, it, stands) }
        }

        /** Whether the walls round [rim] run from it to [floor]: turned over, as they are once the face has passed it, they do not. */
        private fun runsTo(floor: Face, rim: Loop): Boolean {
            val edge = rim.coedges.first().edge
            val (wall, use) = facesOf.getValue(edge).firstNotNullOf { wall ->
                wall.loops.filter { it !== rim }.flatMap { it.coedges }.firstOrNull { it.edge === edge }?.let { wall to it }
            }
            val forth = edge.curve.derivative((edge.start + edge.end) / 2) * (if (use.forward) 1.0 else -1.0)
            val way = floor.edges.first().midpoint - edge.midpoint
            val down = floor.normalAt(floor.edges.first().midpoint).let { it * (way dot it) }
            return ((wall.normalAtMiddleOf(edge) cross forth) dot down) > 0.0
        }

        /** Whether [rim] is the loop round the outside of [face], its other loops all within it. */
        private fun outlines(rim: Loop, face: Face): Boolean =
            face.loops.maxBy { loop -> loop.coedges.map { it.edge.bounds }.reduce(Aabb::union).size.length } === rim

        /** Whether [floor] faces as [face] does. */
        private fun facesAlike(floor: Face, face: Face): Boolean {
            val out = { f: Face -> f.normalAt(f.edges.first().midpoint) }
            return (out(floor) cross out(face)).length <= tolerance.angular && (out(floor) dot out(face)) > 0.0
        }

        /** Whether [face], moved, has passed the floor's loop [floorRim]: each corner of it lies on the other side of it from where it lay. */
        private fun passed(face: Face, floorRim: Loop): Boolean = corners(floorRim).all { passed(face, it) }

        /**
         * Whether [face], moved, has passed [at]: it lies on the other side of it from where it lay. A corner on the face's
         * own surface lay on neither side, as the far rim of a groove's lies in line with the wall before the groove.
         */
        private fun passed(face: Face, at: Vec3): Boolean {
            val side = { surface: Surface -> surface.signedDistance(at) * (if (face.forward) 1.0 else -1.0) }
            val (before, after) = side(face.surface) to side(moved(face))
            return before * after < 0.0 && minOf(abs(before), abs(after)) > tolerance.linear
        }

        /**
         * Whether [face]'s moved surface crosses the floor at an angle round [floorRim], so that the two meet there, and
         * leaves some of the floor beyond, as a plate's bottom round a bore: a floor it has passed all of, as a cylinder's
         * slanted top its bottom is pushed past, is the body turned inside out.
         */
        private fun meetsAcross(face: Face, floor: Face, floorRim: Loop): Boolean {
            val surface = moved(face)
            val left = floor.loops.filter { it !== floorRim }.flatMap(::corners).any { !passed(face, it) }
            return left && corners(floorRim).all { at ->
                (floor.normalAt(at) cross surface.normal(surface.parameters(at))).length >
                    tolerance.angular
            }
        }

        /** The corners of [loop] and the middles of its edges. */
        private fun corners(loop: Loop): List<Vec3> = loop.coedges.flatMap { listOf(it.edge.startVertex.position, it.edge.midpoint) }
    }
}
