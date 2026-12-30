package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Arc
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.Round
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.chainsOf
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.renamed
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Fillet chain indexing and removal scale with local chains:
 * [chainsOf] scales linearly with chain length and unrelated chains, [Rounds.withLater] discovers ending-on
 * candidates locally without scanning unrelated fillet chains, and [Heals.deleteFaces] does not repeat
 * [Rounds.removeFromUnder] when [Rounds.remove] already ran it.
 */
class FilletRemovalWorkTest {
    private val sampleArc = Arc(FILLET_RADIUS, PI / 2.0, convex = true)

    private fun footAssembly(): Triple<Body, Body, FaceName> {
        val base = box(BASE_X, BASE_Y, BASE_Z, Vec3(-BASE_PAD, -BASE_PAD, -BASE_Z), "base")
        val block = box(BLOCK_X, BLOCK_Y, BLOCK_Z, name = "block")
        val sharp = Booleans.union(base, block).orThrow()
        val upright = sharp.edges.single { it.midpoint == Vec3(0.0, 0.0, BLOCK_Z / 2.0) }
        val cornered = Blends.fillet(sharp, listOf(upright), CORNER_RADIUS, "corner").orThrow()
        val pick = cornered.faces.single { it.name.value.startsWith("corner") }.name
        fun roundFootAndEnds(body: Body): Body {
            val top = body.faces.single { it.name == FaceName("base.top") }
            val foot = top.edges.filter { it.curve is Circle || it.midpoint.x == 0.0 || it.midpoint.y == 0.0 }
            val rounded = Blends.fillet(body, foot, RIM_RADIUS, "rim").orThrow()
            val ends = rounded.edges.filter {
                val p = it.midpoint
                (p.x == BLOCK_X && p.y == 0.0) || (p.x == 0.0 && p.y == BLOCK_Y)
            }
            return Blends.fillet(rounded, ends, END_RADIUS, "end").orThrow()
        }
        return Triple(roundFootAndEnds(cornered), roundFootAndEnds(sharp), pick)
    }

    private fun filletedBoxTemplate(): Body {
        val plain = box(SMALL_SIDE, SMALL_SIDE, SMALL_SIDE, name = "t")
        val edge = Blends.edgesBetween(plain, FaceName("t.top"), FaceName("t.side0"))
        return Blends.fillet(plain, edge, FILLET_RADIUS, "r").orThrow()
    }

    private fun unrelatedFilletedBoxes(template: Body, count: Int): List<Body> = (0 until count).map { index ->
        val at = Vec3(UNRELATED_OFFSET + (index % ROW) * SPACING, (index / ROW) * SPACING, 0.0)
        template.transformed(Transform.translation(at)).renamed { FaceName("u$index.${it.value}") }
    }

    @Test
    fun chainsOfScalesLinearlyWithChainLengthAndAskedFaces() {
        fun singleChainSteps(size: Int): Long {
            val names = (0 until size).mapTo(LinkedHashSet()) { FaceName("f$it") }
            val rounds = (0 until size).map { i ->
                Round(FaceName("f$i"), setOf(FaceName("a$i")) to setOf(FaceName("b$i")), sampleArc, emptySet(), names)
            }
            val before = RoundWork.chainSteps
            val chains = chainsOf(rounds, setOf(FaceName("f0")))
            val steps = RoundWork.chainSteps - before
            assertEquals(1, chains.size)
            assertEquals(size, chains.single().size)
            return steps
        }
        val smallSingle = singleChainSteps(SMALL_COUNT)
        val largeSingle = singleChainSteps(LARGE_COUNT)
        assertTrue(smallSingle <= SMALL_COUNT * LINEAR_BOUND, "small chain steps $smallSingle")
        assertTrue(largeSingle <= LARGE_COUNT * LINEAR_BOUND, "large chain steps $largeSingle must scale linearly, not quadratically")

        fun manyChainsSteps(count: Int): Long {
            val rounds = (0 until count).map { i ->
                val name = FaceName("c$i")
                Round(name, setOf(FaceName("a$i")) to setOf(FaceName("b$i")), sampleArc, emptySet(), setOf(name))
            }
            val asked = (0 until count).mapTo(LinkedHashSet()) { FaceName("c$it") }
            val before = RoundWork.chainSteps
            val chains = chainsOf(rounds, asked)
            val steps = RoundWork.chainSteps - before
            assertEquals(count, chains.size)
            return steps
        }
        val largeMany = manyChainsSteps(LARGE_COUNT)
        assertTrue(largeMany <= LARGE_COUNT * LINEAR_BOUND, "many-chain steps $largeMany must scale linearly")

        val single = listOf(
            Round(FaceName("r0"), setOf(FaceName("a")) to setOf(FaceName("b")), sampleArc, emptySet(), setOf(FaceName("r0"))),
        )
        val failed = assertIs<Outcome.Failed>(outcomeOf { chainsOf(single, setOf(FaceName("missing"))) })
        assertEquals(FailureKind.INVALID_INPUT, failed.failure.kind)
    }

    @Test
    fun endingOnWorkDoesNotGrowWithUnrelatedFilletChains() {
        val (finished, _, pick) = footAssembly()
        val template = filletedBoxTemplate()
        fun measure(unrelated: Int): Pair<Set<FaceName>, Long> {
            val others = unrelatedFilletedBoxes(template, unrelated)
            val body = Body(finished.faces + others.flatMap { it.faces })
            // Warm fillet reading once so only endingOn work is measured below.
            Rounds.withSwept(body)
            val before = RoundWork.endingChains
            val later = Rounds.withLater(body, setOf(pick))
            val checked = RoundWork.endingChains - before
            return later to checked
        }
        val (smallLater, smallChecked) = measure(SMALL_COUNT)
        val (largeLater, largeChecked) = measure(LARGE_COUNT)
        assertTrue(smallLater.size > 1, "withLater finds the rim and end fillets over the corner")
        assertEquals(smallLater, largeLater, "withLater returns the same fillets regardless of unrelated chains")
        assertEquals(smallChecked, largeChecked, "endingOn work must not grow from $SMALL_COUNT to $LARGE_COUNT unrelated fillet chains")
    }

    @Test
    fun deletingFilletUnderLaterFilletDoesNotRepeatRemoveFromUnder() {
        val block = box(30.0, 20.0, 10.0)
        val corner = block.vertices.maxBy { it.position.x + it.position.y + it.position.z }
        val top = block.faces.single { it.name == FaceName("box.top") }
        val alongTop = block.edges.filter { (it.startVertex === corner || it.endVertex === corner) && it in top.edges }
        val mitred = Blends.fillet(block, alongTop, MITRE_UNDER, "u").orThrow()
        val rounds = mitred.faces.filter { it.surface is Cylinder }
        val mitre = mitred.edges.single { edge -> rounds.all { edge in it.edges } }
        val upright = mitred.edges.single { edge ->
            mitred.faces.filter { edge in it.edges }.map { it.name.value }.toSet() == setOf("box.side1", "box.side2")
        }
        val finished = Blends.fillet(mitred, listOf(upright, mitre), MITRE_OVER, "o").orThrow()
        val pick = finished.faces.first { (it.surface as? Cylinder)?.radius == MITRE_UNDER }.name

        val expected = assertNotNull(Rounds.removeFromUnder(finished, setOf(pick))).orThrow()
        val reference = checkedProperties(expected)
        val before = RoundWork.fromUnder
        val deleted = Heals.deleteFaces(finished, setOf(pick)).orThrow()
        val fromUnderCalls = RoundWork.fromUnder - before
        assertEquals(1L, fromUnderCalls, "Heals.deleteFaces must not re-run removeDirectFromUnder after underLaid succeeded")
        val actual = checkedProperties(deleted)
        assertNear(reference.volume, actual.volume, relative = VOLUME_TOLERANCE)
        assertEquals(expected.faces.size, deleted.faces.size)
    }

    private companion object {
        const val BASE_X = 60.0
        const val BASE_Y = 50.0
        const val BASE_Z = 10.0
        const val BASE_PAD = 10.0
        const val BLOCK_X = 40.0
        const val BLOCK_Y = 30.0
        const val BLOCK_Z = 20.0
        const val CORNER_RADIUS = 6.0
        const val MITRE_UNDER = 3.0
        const val MITRE_OVER = 1.0
        const val RIM_RADIUS = 2.0
        const val END_RADIUS = 1.0
        const val SMALL_SIDE = 10.0
        const val FILLET_RADIUS = 1.0
        const val UNRELATED_OFFSET = 100.0
        const val SPACING = 20.0
        const val ROW = 40
        const val SMALL_COUNT = 10
        const val LARGE_COUNT = 1_000
        const val LINEAR_BOUND = 3L
        const val VOLUME_TOLERANCE = 1e-6
    }
}
