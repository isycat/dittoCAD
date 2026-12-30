package dittocad.kernel.construct

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.offset
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.over
import dittocad.numbers.Message
import kotlin.concurrent.Volatile
import kotlin.math.abs

/**
 * A chamfer that turns round corners, moved by one of its faces: each stretch runs smoothly on into the next, flat
 * along a straight edge and a cone round a rounded corner, each side set back by its own distance. A face of it
 * moved is the whole chamfer cut that much smaller or larger: it is taken off, its sharp edge back ([Heals]), and cut
 * again at its new size ([Blends.chamferAll]), each stretch under the name it had.
 */
internal object ChamferChains {
    /** A chamfer round corners read off [body]: its [stretches], the body [sharp] without it, and its two setbacks. */
    private class Chain(val body: Body, val stretches: List<Chamfer>, val sharp: Body) {
        val sizes = stretches.first().distances
        val names: Set<FaceName> = stretches.flatMapTo(LinkedHashSet()) { it.faces }
    }

    /** The chain read last: a drag and a search for how far a face goes move one chamfer of one body many times. */
    @Volatile
    private var kept: Chain? = null

    /**
     * [body] with the chamfer [face] is a stretch of moved [distance] along the face's outward normal; null where the
     * face is no stretch of a chamfer that turns round corners at constant setbacks, or that does not come off.
     */
    fun moved(body: Body, face: FaceName, distance: Double, tolerance: Tolerance): Outcome<Body>? {
        val chain = chainOf(body, face, tolerance) ?: return null
        val fine = tolerance.over(body)
        val own = chain.stretches.first { face in it.faces }
        val scale = 1.0 - distance / own.closesAt
        return outcomeOf {
            // Pulled out to where it closes or past, the chamfer is gone and its edges sharp, carrying on so (KB-30).
            val width = maxOf(chain.sizes.first, chain.sizes.second) * scale
            if (width <= fine.linear) chain.sharp else cut(chain, scale, distance, fine, tolerance)
        }
    }

    /** How far out the chamfer [face] is a stretch of goes before it closes to its sharp edge; null where it is none. */
    fun closesAt(body: Body, face: FaceName, tolerance: Tolerance): Double? =
        chainOf(body, face, tolerance)?.stretches?.first { face in it.faces }?.closesAt

    private fun chainOf(body: Body, face: FaceName, tolerance: Tolerance): Chain? =
        kept?.takeIf { it.body === body && face in it.names } ?: read(body, face, tolerance)?.also { kept = it }

    private fun read(body: Body, face: FaceName, tolerance: Tolerance): Chain? {
        val stretches = stretchesOf(body, face, tolerance) ?: return null
        val sharp = Heals.deleteFaces(body, stretches.flatMapTo(LinkedHashSet()) { it.faces }, tolerance).orNull()
        return sharp?.let { Chain(body, stretches, it) }
    }

    /**
     * The stretches of the chamfer that turns round corners [face] is one of, cut the same distances back from the edge
     * throughout. Null where it is none.
     */
    fun stretchesOf(
        body: Body,
        face: FaceName,
        tolerance: Tolerance,
        read: MutableMap<FaceName, Chamfer?> = LinkedHashMap(),
        work: WedgeWork? = null,
    ): List<Chamfer>? {
        val fine = tolerance.over(body)
        val strip = body.facesCalled(face).singleOrNull()?.let { Strips.chainOf(body, it) }?.takeIf { it.size > 1 }
        // Each face of the strip read once, kept in [read] for the other faces of the strip that ask for it again.
        val stretchOf = { piece: Face -> read.getOrPut(piece.name) { ChamferMoves.stretchOf(body, piece.name, tolerance, work) } }
        // The first face of the strip that is no stretch ends the reading: the rest are not read.
        val stretches = strip?.map { stretchOf(it) ?: return null } ?: return null
        return aligned(stretches, fine.linear * EVEN)
    }

    private fun aligned(stretches: List<Chamfer>, near: Double): List<Chamfer>? {
        val (a, b) = stretches.first().distances
        val short = minOf(a, b)
        val long = maxOf(a, b)
        val alike = stretches.all { stretch ->
            val (x, y) = stretch.distances
            abs(minOf(x, y) - short) <= near && abs(maxOf(x, y) - long) <= near
        }
        if (!alike || long - short <= near) return stretches.takeIf { alike }
        // The rails of a cone may be read in the opposite order from the rails of the adjoining plane.
        val ordered = stretches.map { stretch -> stretch.distances.let { (x, y) -> if (x > y) stretch.swapped() else stretch } }
        val firsts = ordered.flatMapTo(LinkedHashSet()) { it.first }
        if (ordered.any { stretch -> stretch.second.any { it in firsts } }) return null
        // A row can name one side along which to measure its first distance.
        val common = ordered.first().second.firstOrNull { name -> ordered.all { name in it.second } }
        return if (common == null) ordered else ordered.map { it.swapped() }
    }

    /** The sharp edges cut at [scale], each new face named for the stretch moved [distance]. */
    private fun cut(chain: Chain, scale: Double, distance: Double, fine: Tolerance, tolerance: Tolerance): Body {
        val sides = chain.stretches.flatMap { stretch -> stretch.first.flatMap { a -> stretch.second.map { b -> a to b } } }.distinct()
        val edges = sides.flatMap { (a, b) -> Blends.edgesBetween(chain.sharp, a, b) }.distinct()
        val (a, b) = chain.sizes
        val even = abs(a - b) <= fine.linear * EVEN
        val along = if (even) emptySet() else sides.mapTo(LinkedHashSet()) { it.first }
        val made = Blends.chamferAll(chain.sharp, edges, a * scale, CUT, tolerance, (if (even) a else b) * scale, along).orFail()
        val stretches = chain.body.facesCalledAny(chain.names)
        val renamed = made.facesSince(chain.sharp).filter { it.name.value.startsWith(CUT) }.associateWith { new ->
            val was = stretches.firstOrNull { lies(new, it, distance, fine) } ?: fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "cut again at its new size, the chamfer has a face that was no stretch of it: a chamfer that comes to turn another way is not built yet",
                at = listOf(new.bounds.center),
                faces = chain.names.toList(),
            )
            listOf(Face(new.surface, new.forward, new.loops, was.name, setOf(was.name)))
        }
        val result = if (renamed.isEmpty()) made else carriedBody(made, renamed, emptyList())
        val findings = BodyCheck.newFindings(result, listOf(chain.body), fine)
        if (findings.isNotEmpty()) {
            fail(FailureKind.INVALID_RESULT, "cut again at its new size, the chamfer leaves no whole solid", faces = chain.names.toList())
        }
        return result
    }

    /** Whether [new] lies where [was], a stretch of the chamfer, lies once moved [distance] along its normal. */
    private fun lies(new: Face, was: Face, distance: Double, tolerance: Tolerance): Boolean {
        val moved = was.surface.offset(distance * (if (was.forward) 1.0 else -1.0))
        return new.surface::class == was.surface::class &&
            new.edges.all { abs(moved.signedDistance(it.midpoint)) <= tolerance.linear * EVEN }
    }

    /** What the faces cut anew are named after until each is named for its stretch. */
    private const val CUT = "chamfer~"

    /** How many times the tolerance two distances may differ by and be the one distance, as a file holds them. */
    private const val EVEN = 64.0
}
