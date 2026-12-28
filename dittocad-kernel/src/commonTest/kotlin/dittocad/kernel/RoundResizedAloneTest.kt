package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Round
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.endToEndRun
import dittocad.kernel.construct.removeAlone
import dittocad.kernel.construct.resizedApart
import dittocad.kernel.construct.retainedSizes
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.math.nextUp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A block's upright edge rounded, then the top edges that meet it rounded at the same radius after, as a file's solid
 * holds where one row rounded the upright edge and a later row the top's: one chain of fillets. Resizing the first
 * row's fillet alone leaves the later row's at its own radius, the later fillets ending on the resized one; resizing
 * the chain takes them all. The fillet resized keeps its own name, though the top's beside it lie on its two faces too.
 */
class RoundResizedAloneTest {
    @Test
    fun onlyTheRetainedRunIsReadForItsSize() {
        val run = Rounds.of(rounded())
        assertTrue(run.isNotEmpty())
        for (others in listOf(10, 1000)) {
            val reads = mutableListOf<Int>()
            val rounds = object : AbstractList<Round>() {
                override val size = others + run.size

                override fun get(index: Int): Round = run[index % run.size].also { reads += index }
            }
            assertTrue(retainedSizes(rounds.subList(0, run.size), Tolerance.DEFAULT).isEmpty())
            assertEquals(run.indices.toList(), reads)
        }
    }

    @Test
    fun onlyReadingsOfOneRadiusAreKeptTogether() {
        val block = box(LENGTH, DEPTH, HEIGHT)
        val rounded = Blends.fillet(block, block.edges.toList(), RADIUS, TOP).orThrow()
        val wall = rounded.faces.first { it.surface is Cylinder }
        val cylinder = wall.surface as Cylinder
        val shifted = cylinder.copy(radius = cylinder.radius.nextUp())
        val changed = Face(shifted, wall.forward, wall.loops, wall.name, wall.origins)
        val imported = Body(rounded.faces.map { if (it === wall) changed else it })
        val upright = setOf(uprightOf(imported).first { it != wall.name })
        val rest = Rounds.of(imported).filterNot { it.face in upright }
        val expected = listOf(wall.name to RADIUS)
        assertEquals(expected, retainedSizes(rest, Tolerance.DEFAULT))
        assertEquals(expected, retainedSizes(rest.reversed(), Tolerance.DEFAULT))
        val made = Rounds.resize(imported, upright, LARGER, alone = true).orThrow()
        val clean = Rounds.resize(rounded, upright, LARGER, alone = true).orThrow()
        assertEquals(checkedProperties(clean).volume, checkedProperties(made).volume, NEAR)
        assertTrue(retainedSizes(Rounds.of(made), Tolerance.DEFAULT).isEmpty())
        assertEquals(LARGER, Rounds.roundOf(made, upright.single())?.radius)
    }

    @Test
    fun aRowsOwnFilletIsResizedAloneAndTheRestOfItsChainKeepsItsRadius() {
        val rounded = rounded()
        val upright = uprightOf(rounded)
        val made = Rounds.resize(rounded, upright, LARGER, alone = true).orThrow()
        checkedProperties(made)
        val standing = uprightOf(made)
        assertEquals(upright, standing, "the upright fillet keeps its name, not one of the top's beside it")
        val radii = Rounds.of(made).groupBy({ it.face in standing }, { it.radius })
        assertTrue(radii.getValue(true).all { abs(it - LARGER) <= NEAR }, "the upright fillet resized: ${radii[true]}")
        assertTrue(radii.getValue(false).all { abs(it - RADIUS) <= NEAR }, "the top's fillets at their own radius: ${radii[false]}")
    }

    @Test
    fun resizingTheChainTakesEveryFilletOfIt() {
        val rounded = rounded()
        val upright = uprightOf(rounded)
        val made = Rounds.resize(rounded, upright, LARGER).orThrow()
        assertEquals(emptyList(), Rounds.of(made).map { it.radius }.filter { abs(it - LARGER) > NEAR }, "every fillet of the chain resized")
    }

    /**
     * A block whose corner is cut off by a flat narrower than the fillets on its top: with the whole chain off, the flat's
     * fillet has nowhere to go back to. The volumes are those of the block's outline set in at each height by each fillet.
     */
    @Test
    fun aFilletBesideAnEdgeShorterThanItsRadiusIsResizedAlone() {
        val outline = listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(40.0, 30.0), Vec2(1.0, 30.0), Vec2(0.0, 29.0))
        val block = Solids.extrude(Profile.polygon(outline), Frame(Vec3.ZERO, Vec3.X, Vec3.Y), 20.0, "block").orThrow()
        val ends = listOf(Vec3(0.0, 0.0, 20.0), Vec3(0.0, 29.0, 20.0), Vec3(1.0, 30.0, 20.0), Vec3(40.0, 30.0, 20.0))
        val edges = ends.zipWithNext { a, b -> block.edges.single { it.midpoint.distanceTo((a + b) / 2.0) <= NEAR } }
        val body = Blends.fillet(block, edges, 2.0, TOP).orThrow()
        assertEquals(23931.0498, body.properties.volume, 1e-3)
        val long = body.faces.filter { it.surface is Cylinder }.minBy { it.bounds.minY }.name
        listOf(1.0 to 23949.3295, 3.0 to 23899.9436, 5.0 to 23799.0945).forEach { (radius, volume) ->
            val made = Rounds.resize(body, setOf(long), radius, alone = true).orThrow()
            assertEquals(volume, checkedProperties(made).volume, 1e-3, "resized to $radius")
        }
        val fillets = Rounds.of(body).mapTo(LinkedHashSet()) { it.face }
        assertEquals(fillets, Rounds.endToEndRun(body, long, fitted = true), "it runs on across the mitres it meets the others in")
        val bare = checkedProperties(Rounds.removeAlone(body, setOf(long)).orThrow())
        assertTrue(bare.volume > body.properties.volume, "the edge is sharp again")
        assertEquals(2, Rounds.of(Rounds.removeAlone(body, setOf(long)).orThrow()).size, "the others stay")
    }

    /**
     * A bracket's top edge running round its rounded inside corner. Its two straight fillets each end where the corner
     * begins, and one laid back alone would run on there into the bracket: the run goes back as one.
     */
    @Test
    fun aRunRoundAnInsideCornerGoesBackAsOne() {
        val outline = listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(40.0, 15.0), Vec2(15.0, 15.0), Vec2(15.0, 40.0), Vec2(0.0, 40.0))
        val sharp = Solids.extrude(Profile.polygon(outline), Frame(Vec3.ZERO, Vec3.X, Vec3.Y), 10.0, "bracket").orThrow()
        val inside = sharp.edges.single { it.midpoint.distanceTo(Vec3(15.0, 15.0, 5.0)) <= NEAR }
        val bracket = Blends.fillet(sharp, listOf(inside), 5.0, UPRIGHT).orThrow()
        val start = bracket.edges.single { it.midpoint.distanceTo(Vec3(30.0, 15.0, 10.0)) <= NEAR }
        val run = Blends.tangentEdges(bracket, listOf(start))
        val rounded = Blends.fillet(bracket, run, 1.0, TOP).orThrow()
        val faces = rounded.faces.map { it.name }.filterTo(LinkedHashSet()) { it.value.startsWith(TOP) }
        assertEquals(3, faces.size)
        val made = checkedProperties(checkNotNull(Rounds.resizedApart(rounded, faces, 2.0, Tolerance.DEFAULT)))
        assertEquals(Blends.fillet(bracket, run, 2.0, TOP).orThrow().properties.volume, made.volume, NEAR)
    }

    /** The block with its upright edge at the corner rounded, then the top's two edges meeting it. */
    private fun rounded(): Body {
        val block = box(LENGTH, DEPTH, HEIGHT)
        val first = Blends.fillet(block, listOf(block.edges.single(::isUpright)), RADIUS, UPRIGHT).orThrow()
        val top = first.edges.filter(::meetsCornerOnTop)
        return Blends.fillet(first, top, RADIUS, TOP).orThrow()
    }

    /** The fillet faces of [body] round the upright edge: cylinders whose axis stands along z. */
    private fun uprightOf(body: Body): Set<FaceName> = body.faces
        .filter { face -> (face.surface as? Cylinder)?.let { abs(abs(it.frame.z.z) - 1) <= NEAR } == true }
        .mapTo(HashSet()) { it.name }

    private fun isUpright(edge: Edge): Boolean = edge.midpoint.let { abs(it.x) <= NEAR && abs(it.y) <= NEAR }

    /** A straight top edge along x = 0 or y = 0, which meet the rounded upright edge. */
    private fun meetsCornerOnTop(edge: Edge): Boolean {
        val (a, b) = edge.startVertex.position to edge.endVertex.position
        val onTop = abs(a.z - HEIGHT) <= NEAR && abs(b.z - HEIGHT) <= NEAR
        return onTop && ((abs(a.x) <= NEAR && abs(b.x) <= NEAR) || (abs(a.y) <= NEAR && abs(b.y) <= NEAR))
    }

    private companion object {
        const val LENGTH = 40.0
        const val DEPTH = 20.0
        const val HEIGHT = 10.0
        const val RADIUS = 1.0
        const val LARGER = 1.5
        const val UPRIGHT = "upright"
        const val TOP = "top"
        const val NEAR = 1e-6
    }
}
