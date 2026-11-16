package dittocad.kernel.construct

import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import kotlin.math.abs

/**
 * A step a flat face has moved past: the [walls] that ran from its loop [rim] to a [floor] that faces the same way, as
 * a counterbore's from a plate's top down to its floor, or a boss's up to its top.
 */
internal class PassedStep(val face: Face, val rim: Loop, val walls: Set<Face>, val floor: Face, val floorRim: Loop)

/**
 * [body] with each of [steps] gone: its walls and its floor taken out, and the floor's other loops, the openings in it,
 * now loops of the face that moved past it, which faces the same way. A plate's top pushed below its counterbores' floors
 * keeps the holes beneath them; a top pulled above a boss's top no longer has the boss's loop. The faces keep their
 * names. The edges the floor had with the faces below its openings, [made], are now the moved face's, on no curve yet:
 * where the two meet is found for them, which is all a [Resurfacing] asks before it places them on the moved surfaces.
 */
internal class StepsPassed(private val body: Body, private val steps: List<PassedStep>) {
    val made: Set<Edge> = steps.flatMap { step ->
        step.floor.loops.filter { it !== step.floorRim }.flatMap { it.coedges.map { c -> c.edge } }
    }.toSet()

    fun result(): Body {
        val gone = steps.flatMap { it.walls + it.floor }.toSet()
        val rims = steps.groupBy { it.face }
        return Body(
            body.faces.filterNot { it in gone }.map { face ->
                val passed = rims[face] ?: return@map face
                val left = face.loops.filterNot { loop -> passed.any { it.rim === loop } }
                Face(
                    face.surface,
                    face.forward,
                    left + passed.flatMap { step ->
                        step.floor.loops.filter { it !== step.floorRim }
                    },
                    face.name,
                    face.origins,
                )
            },
        )
    }

    companion object {
        /**
         * The steps of [body] a flat face that moves onto [moved] has passed: each loop of it whose every edge is shared
         * with a face that stays, those faces, its walls, meeting each other, the loop, and one flat face more that stays,
         * its floor, along one loop of the floor's, the floor facing as the face does and lying on the other side of its
         * moved surface from where it lay. A floor the moved face only reaches, lying on it, is no step passed yet.
         */
        fun of(body: Body, facesOf: Map<Edge, List<Face>>, moved: (Face) -> Surface, stays: (Face) -> Boolean, tolerance: Tolerance) =
            Finder(facesOf, moved, stays, tolerance).let { finder ->
                body.faces.filter {
                    it.surface is Plane && !stays(it)
                }.flatMap { face -> face.loops.mapNotNull { finder.passedAt(face, it) } }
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
            val floor = beyond.map { it.second }.distinct().singleOrNull()
                ?.takeIf { it.surface is Plane && it !== face && stays(it) && facesAlike(it, face) && passed(face, it) }
            val floorRim = floor?.loops?.singleOrNull { loop -> loop.coedges.all { it.edge in floorEdges } }
                ?.takeIf { it.coedges.size == floorEdges.size }
            return floorRim?.let { PassedStep(face, rim, walls, floor, it) }
        }

        /** Whether [floor] faces as [face] does. */
        private fun facesAlike(floor: Face, face: Face): Boolean {
            val out = { f: Face -> f.normalAt(f.edges.first().midpoint) }
            return (out(floor) cross out(face)).length <= tolerance.angular && (out(floor) dot out(face)) > 0.0
        }

        /** Whether [face], moved, has passed [floor]: the floor lies on the other side of it from where it lay. */
        private fun passed(face: Face, floor: Face): Boolean {
            val at = floor.edges.first().midpoint
            val side = { surface: Surface -> surface.signedDistance(at) * (if (face.forward) 1.0 else -1.0) }
            val (before, after) = side(face.surface) to side(moved(face))
            return before * after < 0.0 && abs(after) > tolerance.linear
        }
    }
}
