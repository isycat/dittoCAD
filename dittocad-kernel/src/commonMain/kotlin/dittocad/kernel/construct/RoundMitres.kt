package dittocad.kernel.construct

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs

// Where a round crosses the foot of an upright round, its two straight runs meet in a mitre once the upright is sharp.
internal class RoundMitres(private val body: Body, private val tolerance: Tolerance) {
    private fun round(name: FaceName) = Rounds.roundOf(body, name, tolerance)

    private fun Round.otherSide(side: FaceName): FaceName? {
        val a = sides.first.singleOrNull() ?: return null
        val b = sides.second.singleOrNull() ?: return null
        return when (side) {
            a -> b
            b -> a
            else -> null
        }
    }

    private class Crossing(val wall: FaceName, val sides: Set<FaceName>, val ends: List<FaceName>) {
        fun joined(made: Body): Boolean {
            val a = made.faceOfName(ends.first()) ?: return false
            val b = made.faceOfName(ends.last()) ?: return false
            val seam = a.edges.singleOrNull { b in made.facesOn(it) } ?: return false
            if (seam.curve !is Ellipse) return false
            val corners = listOf(seam.startVertex, seam.endVertex).map { vertex ->
                made.facesAt.getValue(vertex).filter { it !== a && it !== b }.map { it.name }.toSet()
            }
            return setOf(wall) in corners && sides in corners
        }
    }

    fun removed(picks: Set<FaceName>): Body? {
        val first = picks.firstNotNullOfOrNull(::round) ?: return null
        val chain = (first.chain + first.face).takeIf { it.containsAll(picks) } ?: return null
        val base = chain.mapNotNull(::round)
        val over = capsOver(base, chain)?.takeIf { it.isNotEmpty() } ?: return null
        val crossings = over.map { (key, caps) -> crossing(key.first, key.second, caps) ?: return null }
        val strips = over.values.flatten()
        val closing = chain + strips.map { it.face }
        val rails = (base + strips).flatMapTo(LinkedHashSet()) { it.rails }
        val made = Resurfacing(body, Unrounding(closing, rails), tolerance).result()
        return made.takeIf { crossings.all { it.joined(made) } }
    }

    /** The rounds of the uprights' own size that cross them, by the upright and the wall each runs along; null where an upright is gone. */
    private fun capsOver(base: List<Round>, chain: Collection<FaceName>): Map<Pair<Round, FaceName>, List<Round>>? =
        base.flatMap { upright ->
            val face = body.faceOfName(upright.face) ?: return null
            val beside = if (face.surface is Cylinder) body.facesBeside(face).filter { it.name !in chain } else emptyList()
            beside.mapNotNull { other ->
                RoundWork.mitreNeighbours++
                val cap = round(other.name)
                val wall = cap?.otherSide(upright.face)
                if (cap == null || wall == null || !alike(cap, upright)) null else (upright to wall) to cap
            }
        }.groupBy({ it.first }, { it.second })

    private fun alike(cap: Round, upright: Round) = abs(cap.radius - upright.radius) <= upright.radius * Rounds.RADII

    private fun crossing(upright: Round, wall: FaceName, caps: List<Round>): Crossing? {
        if (body.faceOfName(wall)?.surface !is Plane) return null
        val sides = setOf(upright.sides.first.singleOrNull() ?: return null, upright.sides.second.singleOrNull() ?: return null)
        if (sides.size != 2 || sides.any { body.faceOfName(it)?.surface !is Plane }) return null
        val ends = endsBeside(upright, wall, caps)?.takeIf { it.size == 2 } ?: return null
        val reached = ends.map { end -> round(end.name)?.takeIf { alike(it, upright) }?.otherSide(wall) ?: return null }
        return Crossing(wall, sides, ends.map { it.name }).takeIf { reached.toSet() == sides }
    }

    private fun endsBeside(upright: Round, wall: FaceName, caps: List<Round>): List<Face>? {
        val names = caps.mapTo(LinkedHashSet()) { it.face }
        val ends = names.flatMap { name ->
            val cap = body.faceOfName(name) ?: return null
            body.facesBeside(cap).filter { it.name != upright.face && it.name != wall && it.name !in names }
        }.distinct()
        return ends.takeIf { faces -> faces.all { it.surface is Cylinder } }
    }
}
