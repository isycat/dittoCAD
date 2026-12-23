package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.reachable

internal class PocketRim(private val fit: Tolerance) {
    fun attached(slot: Face, made: Body, beside: (Face) -> Set<Face> = made::facesBeside): Body {
        val rim = pocket(slot) ?: return made
        val cap = made.facesAnswering(slot.name).singleOrNull { face ->
            pocket(face)?.let { same(rim, it) } == true
        } ?: return made
        return if (separate(slot, rim, cap, made)) {
            val piece = reachable(cap) { beside(it).toList() }
            val solid = MassProperties.of(Body(piece)).volume > 0.0
            if (solid) without(made, piece) else made
        } else {
            made
        }
    }

    private fun without(made: Body, piece: List<Face>): Body {
        val result = carriedBody(made, piece.associateWith { emptyList() }, emptyList())
        return if (BodyCheck.soundSince(result, listOf(made), fit)) result else made
    }

    private fun separate(slot: Face, rim: Loop, cap: Face, made: Body): Boolean {
        val outer = slot.loops.single { it !== rim }
        val shell = made.shelledHeld.value
        val loose = shell.shellOf(cap)
        val held = outer.coedges.map { use ->
            val edge = made.facesOn(use.edge)
            if (edge.size != 2) return false
            shell.shellOf(edge.first())
        }
        return held.distinct().size == 1 && loose !in held
    }

    private fun pocket(face: Face): Loop? {
        if (face.surface !is Plane || face.loops.size != 2) return null
        val normal = face.normalAtMiddleOf(face.edges.first())
        return face.loops.singleOrNull { hole(it, normal) }
    }

    private fun hole(loop: Loop, normal: Vec3): Boolean {
        if (loop.coedges.any { it.edge.curve !is Line }) return false
        val origin = loop.coedges.first().startVertex.position
        val area = loop.coedges.sumOf { use ->
            ((use.startVertex.position - origin) cross (use.endVertex.position - origin)) dot normal
        }
        return area < -fit.linear * fit.linear
    }

    private fun same(a: Loop, b: Loop): Boolean {
        if (a.coedges.size != b.coedges.size) return false
        val point = a.coedges.first().startVertex.position
        val start = b.coedges.indexOfFirst { it.startVertex.position.distanceTo(point) <= fit.linear }
        return start >= 0 && a.coedges.indices.all { i ->
            val other = b.coedges[(i + start) % b.coedges.size]
            a.coedges[i].startVertex.position.distanceTo(other.startVertex.position) <= fit.linear
        }
    }
}
