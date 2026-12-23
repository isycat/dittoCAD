package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.StripOpening
import dittocad.kernel.construct.TurnedOpening
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class StripOpeningTest {
    private val fit = Tolerance.DEFAULT
    private val top = FaceName("box.top")
    private val front = FaceName("box.side0")

    private fun chamfered(): Body {
        val stock = box(40.0, 30.0, 20.0)
        val uprights = (0..3).flatMap { Blends.edgesBetween(stock, FaceName("box.side$it"), FaceName("box.side${(it + 1) % 4}")) }
        val rounded = Blends.fillet(stock, uprights, 2.0, "u").orThrow()
        return Blends.chamfer(rounded, assertNotNull(rounded.faceNamed(top)).edges, 1.0, "c").orThrow()
    }

    private fun bevel(): Pair<Body, Face> {
        val body = chamfered()
        val strip = body.faces.single { face ->
            face.surface is Plane && body.facesBeside(face).map { it.name }.containsAll(listOf(top, front))
        }
        return body to strip
    }

    @Test
    fun aBevelOpensExactlyBetweenBothOffsetPlanes() {
        val (body, strip) = bevel()
        for (t in listOf(0.2, 0.4)) {
            val closed = checkedProperties(Shells.shell(body, t, emptySet(), "s").orThrow()).volume
            val opened = Shells.shell(body, t, setOf(strip.name), "s").orThrow()
            val mouth = (1 - 2 * t) * sqrt(2.0)
            val removed = 36 * t * (mouth + t)
            assertNear(closed - removed, checkedProperties(opened).volume, what = "a passage between the two inner planes")
            assertEquals(1, opened.shells.size)
            val center = strip.bounds.center
            assertEquals(Containment.OUTSIDE, opened.locate(center, fit))
            assertEquals(Containment.OUTSIDE, opened.locate(center - strip.normalAt(center) * t, fit))
        }
    }

    @Test
    fun wallsThatMeetAtTheMouthCannotLeaveAnOpening() {
        val (body, strip) = bevel()
        val failure = assertIs<Outcome.Failed>(Shells.shell(body, 0.5, setOf(strip.name), "s")).failure
        assertEquals(FailureKind.INVALID_INPUT, failure.kind)
        assertTrue(failure.faces.containsAll(listOf(strip.name, top, front)))
    }

    @Test
    fun wallsThatCrossInsideThePartKeepTheOutsideAndMeetAtASharpCorner() {
        val (body, strip) = bevel()
        val t = 0.75
        val closed = checkedProperties(Shells.shell(body, t, emptySet(), "s").orThrow()).volume
        val made = Shells.shell(body, t, setOf(strip.name), "s").orThrow()
        val depth = (2 * t - 1) / sqrt(2.0)
        val height = t - depth
        val center = strip.bounds.center
        val normal = strip.normalAt(center)
        assertNear(closed - 36 * height * height, checkedProperties(made).volume)
        assertEquals(2, made.shells.size)
        assertEquals(Containment.BOUNDARY, made.locate(center, fit))
        assertEquals(Containment.INSIDE, made.locate(center - normal * (depth / 2), fit))
        assertEquals(Containment.OUTSIDE, made.locate(center - normal * (depth + height / 2), fit))
    }

    @Test
    fun aTurnOpensOnlyBetweenTheShaftAndCapOffsets() {
        val body = chamfered()
        val turns = body.faces.filter { it.surface is Cone }
        assertEquals(4, turns.size)
        fun cube(value: Double) = value * value * value
        for (t in listOf(0.2, 0.4)) {
            val closed = checkedProperties(Shells.shell(body, t, emptySet(), "s").orThrow()).volume
            val radius = 2.0 - t
            val depth = sqrt(2.0) * t
            fun band(offset: Double, low: Double, high: Double) =
                radius * radius * (high - low) - (cube(2.0 - low - offset) - cube(2.0 - high - offset)) / 3
            val removed = PI / 4 * (band(depth, t - depth, 1 - t) - band(0.0, t, 1 - t))
            turns.forEach { turn ->
                val opened = Shells.shell(body, t, setOf(turn.name), "s").orThrow()
                assertNear(closed - removed, checkedProperties(opened).volume, what = "a quarter of the annular passage")
                assertEquals(1, opened.shells.size)
            }
        }
        val slot = turns.first()
        val blocked = assertIs<Outcome.Failed>(Shells.shell(body, 0.5, setOf(slot.name), "s")).failure
        assertEquals(FailureKind.INVALID_INPUT, blocked.kind)
        assertTrue(blocked.faces.containsAll(listOf(slot.name, top)))
    }

    @Test
    fun theSectionOnlyReadsTheFourLocalNeighbours() {
        val (part, strip) = bevel()
        for (count in listOf(10, 1000)) {
            val distant = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (50.0 + it * 2.0), "box$it").faces }
            val body = Body(part.faces + distant)
            for (thickness in listOf(0.2, 0.75)) {
                checkSection(part, strip, body, thickness)
            }
        }
    }

    private fun checkSection(part: Body, strip: Face, body: Body, thickness: Double) {
        var seen = 0
        assertNotNull(
            StripOpening.between(strip, thickness, fit) {
                seen++
                body.facesOn(it)
            },
        )
        assertEquals(4, seen)
        val cone = part.faces.first { it.surface is Cone }
        var read = 0
        var asked = false
        TurnedOpening(body, thickness, fit) {
            read++
            body.facesOn(it)
        }.opened(cone.name, "s") {
            asked = true
            null
        }
        assertTrue(asked)
        assertEquals(4, read)
    }
}
