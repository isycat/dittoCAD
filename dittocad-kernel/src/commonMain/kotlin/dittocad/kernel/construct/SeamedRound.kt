package dittocad.kernel.construct

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs

// A section used both ways on a closed round fixes its radius even where another round cuts away a rail.
internal class SeamedRound private constructor(
    private val rolled: RolledRound,
    private val walls: List<Face>,
    private val fitted: RoundAnew.Made,
    val support: Face,
    val seam: Edge,
) : RoundAnew by rolled {
    override fun made(placing: RoundAnew.Placing) = if (walls.all { placing.surfaceOf(it) === it.surface }) {
        fitted
    } else {
        rolled.made(placing)
    }

    companion object {
        fun of(face: Face, remade: Set<FaceName>, beside: (Face) -> List<Pair<Edge, Face>>, tolerance: Tolerance): SeamedRound? {
            val seam = sectionOf(face) ?: return null
            val section = seam.curve as Circle
            val rails = beside(face).mapNotNull { (edge, other) ->
                other.takeIf { it.name !in remade && lengthwise(edge, face, it, tolerance) }
            }.distinct()
            val sides = bySurface(rails, tolerance)
            if (sides.size != 2 || !rails.all { it.tangentTo(section, tolerance) }) return null
            return outcomeOf {
                val rolled = RolledRound(face, sides.first() to sides.last(), tolerance)
                val fitted = rolled.made(Still)
                val circle = fitted.section(seam, null) as? Circle ?: return@outcomeOf null
                val matches = circle.frame.origin.distanceTo(section.frame.origin) <= tolerance.linear &&
                    (circle.frame.z cross section.frame.z).length * section.radius <= tolerance.linear
                val support = Face(fitted.surface, face.forward != fitted.turned, face.loops, face.name, face.origins)
                SeamedRound(rolled, rails, fitted, support, seam).takeIf { matches }
            }.orNull()
        }

        private fun Face.tangentTo(section: Circle, tolerance: Tolerance): Boolean =
            abs(abs(surface.signedDistance(section.frame.origin)) - section.radius) <= tolerance.linear

        private fun sectionOf(face: Face): Edge? {
            if (face.surface !is BSplineSurface) return null
            val edge = face.edges.singleOrNull { it.curve is Circle } ?: return null
            val uses = face.loops.flatMap { it.coedges }
            val onSeam = uses.filter { it.edge === edge }
            return edge.takeIf {
                uses.size == face.edges.size + 1 && onSeam.size == 2 && onSeam.first().forward != onSeam.last().forward
            }
        }
    }

    private object Still : RoundAnew.Placing {
        override fun surfaceOf(face: Face) = face.surface

        override fun gone(face: Face, p: Vec3) = Vec3.ZERO
    }
}
