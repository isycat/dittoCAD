package dittocad.kernel

import dittocad.kernel.blend.BlendWork
import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class RoundChordTest {
    private val shaftRadius = 2.0
    private val length = 7.0
    private val height = 10.0
    private val radius = 0.5
    private val tolerance = Tolerance.DEFAULT

    private fun shaft(): Body {
        val whole = Solids.cylinder(shaftRadius, height, "shaft").orThrow()
        val reach = shaftRadius + radius
        val origin = Vec3(-reach, -reach, (height - length) / 2)
        val slot = Solids.box(Vec3(2 * reach, reach, length), "slot", Frame.WORLD.copy(origin = origin)).orThrow()
        return Booleans.subtract(whole, slot).orThrow()
    }

    private fun selected(shaft: Body, x: Double) = shaft.edges.single {
        it.curve is Line && it.midpoint.distanceTo(Vec3(x, 0.0, height / 2)) <= tolerance.linear
    }

    // Subtract the sector of the fillet circle and its centre's triangle from the sector of the shaft.
    private fun section(): Double {
        val distance = shaftRadius - radius
        val turn = asin(radius / distance)
        val centre = sqrt(distance * distance - radius * radius)
        val sector = radius * radius * (turn + PI / 2)
        val triangle = centre * shaftRadius * sin(turn) - radius * (shaftRadius * cos(turn) - centre)
        return (shaftRadius * shaftRadius * turn - sector - triangle) / 2
    }

    @Test
    fun theEndOfACutAlongAShaftHasTwoInternallyTangentArcs() {
        val blank = shaft()
        val volume = checkedProperties(blank).volume
        for (x in listOf(shaftRadius, -shaftRadius)) {
            val made = Blends.fillet(blank, listOf(selected(blank, x)), radius, "round").orThrow()
            assertNear(volume - length * section(), checkedProperties(made).volume)
            val band = made.faces.single { (it.surface as? Cylinder)?.radius == radius }
            val rails = band.edges.filter { it.curve is Line }
            assertEquals(2, rails.size)
            for (rail in rails) {
                val wall = made.facesOn(rail).single { it !== band }
                assertNear(1.0, band.normalAt(rail.midpoint) dot wall.normalAt(rail.midpoint))
            }
        }
    }

    @Test
    fun selectingBothRailsRemovesBothSections() {
        val blank = shaft()
        val rails = listOf(selected(blank, shaftRadius), selected(blank, -shaftRadius))
        val made = Blends.fillet(blank, rails, radius, "round").orThrow()
        assertNear(2 * length * section(), checkedProperties(blank).volume - checkedProperties(made).volume)
        assertEquals(2, made.faces.count { (it.surface as? Cylinder)?.radius == radius })
    }

    @Test
    fun theSameChordsAreComparedWithUnrelatedVolumesPresent() {
        val blank = shaft()
        val edge = selected(blank, shaftRadius)
        fun checks(count: Int): Long {
            val others = (1..count).flatMap {
                Solids.box(Vec3(1.0, 1.0, 1.0), "other$it", Frame.WORLD.copy(origin = Vec3.X * (10.0 * it))).orThrow().faces
            }
            val model = Body(blank.faces + others)
            val before = BlendWork.pairs
            val made = Blends.fillet(model, listOf(edge), radius, "round").orThrow()
            assertSame(others.last(), made.faceCalled(others.last().name))
            return BlendWork.pairs - before
        }
        val count = checks(10)
        assertTrue(count > 0)
        assertEquals(count, checks(1000))
    }
}
