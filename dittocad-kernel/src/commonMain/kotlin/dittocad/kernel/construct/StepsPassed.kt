package dittocad.kernel.construct

import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import kotlin.math.abs

/**
 * A step a face has moved past: the [walls] that ran from its loop [rim] to a [floor], as a counterbore's from a plate's
 * top down to its floor, or a boss's up to its top, where the floor faces as the face does and goes too; or as a short
 * bore's from a countersink widened past it down to the plate's bottom, where the floor meets the face at an angle and
 * [stays], the face now ending on it.
 */
internal class PassedStep(val face: Face, val rim: Loop, val walls: Set<Face>, val floor: Face, val floorRim: Loop, val stays: Boolean)

/**
 * [body] with each of [steps] gone: its walls taken out, and a floor that faces as the face that moved past it does too,
 * the floor's other loops, the openings in it, now loops of that face. A plate's top pushed below its counterbores'
 * floors keeps the holes beneath them; a top pulled above a boss's top no longer has the boss's loop. A floor that stays
 * gives the face its loop round the walls instead, the two now meeting along it: a countersink widened past its bore
 * goes on through to the plate's bottom. The faces keep their names. The edges the floor had with the faces below its
 * openings, or the loop it now shares with the face, [made], are now the moved face's, on no curve yet: where the two
 * meet is found for them, which is all a [Resurfacing] asks before it places them on the moved surfaces.
 */
internal class StepsPassed(private val body: Body, private val steps: List<PassedStep>) {
    val made: Set<Edge> = steps.flatMap { step -> taken(step).flatMap { it.coedges.map { c -> c.edge } } }.toSet()

    /** The loops of [step]'s floor that its face takes in place of its rim: the floor's openings, or its loop round the walls. */
    private fun taken(step: PassedStep): List<Loop> =
        if (step.stays) listOf(step.floorRim.reversed()) else step.floor.loops.filter { it !== step.floorRim }

    fun result(): Body {
        val gone = steps.flatMap { if (it.stays) it.walls else it.walls + it.floor }.toSet()
        val rims = steps.groupBy { it.face }
        return Body(
            body.faces.filterNot { it in gone }.map { face ->
                val passed = rims[face] ?: return@map face
                val left = face.loops.filterNot { loop -> passed.any { it.rim === loop } }
                Face(
                    face.surface,
                    face.forward,
                    left + passed.flatMap(::taken),
                    face.name,
                    face.origins,
                )
            },
        )
    }

    companion object {
        /**
         * The steps of [body] a face that moves onto [moved] has passed: each loop of it whose every edge is shared with
         * a face that stays, those faces, its walls, meeting each other, the loop, and one face more that stays, its
         * floor, along one loop of the floor's, every corner of that loop lying on the other side of the face's moved
         * surface from where it lay. A flat floor facing as a flat face does goes with the walls; one the face's moved
         * surface meets at an angle round that loop stays. A floor the moved face only reaches, lying on it, is no step
         * passed yet; one it neither meets nor faces as, as a plate's bottom its top is pushed past, is the body turned
         * inside out, not a step.
         */
        fun of(body: Body, facesOf: Map<Edge, List<Face>>, moved: (Face) -> Surface, stays: (Face) -> Boolean, tolerance: Tolerance) =
            Finder(facesOf, moved, stays, tolerance).let { finder ->
                body.faces.filterNot(stays).flatMap { face -> face.loops.mapNotNull { finder.passedAt(face, it) } }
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
            val goes = face.surface is Plane && floor.surface is Plane && facesAlike(floor, face)
            return floor.loops.singleOrNull { loop -> loop.coedges.all { it.edge in floorEdges } }
                ?.takeIf { it.coedges.size == floorEdges.size && passed(face, it) && (goes || meetsAcross(face, floor, it)) }
                ?.let { PassedStep(face, rim, walls, floor, it, stays = !goes) }
        }

        /** Whether [floor] faces as [face] does. */
        private fun facesAlike(floor: Face, face: Face): Boolean {
            val out = { f: Face -> f.normalAt(f.edges.first().midpoint) }
            return (out(floor) cross out(face)).length <= tolerance.angular && (out(floor) dot out(face)) > 0.0
        }

        /** Whether [face], moved, has passed the floor's loop [floorRim]: each corner of it lies on the other side of it from where it lay. */
        private fun passed(face: Face, floorRim: Loop): Boolean = corners(floorRim).all { passed(face, it) }

        /** Whether [face], moved, has passed [at]: it lies on the other side of it from where it lay. */
        private fun passed(face: Face, at: Vec3): Boolean {
            val side = { surface: Surface -> surface.signedDistance(at) * (if (face.forward) 1.0 else -1.0) }
            val (before, after) = side(face.surface) to side(moved(face))
            return before * after < 0.0 && abs(after) > tolerance.linear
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
