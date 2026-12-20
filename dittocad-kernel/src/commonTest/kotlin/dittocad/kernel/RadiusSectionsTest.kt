package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.RadiusSections
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.resizedAtTrims
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RadiusSectionsTest {
    private val radius = 5.0
    private val reduced = 4.5
    private val height = 4.0
    private val bevel = 0.5

    private fun plate(): Body {
        val outline = Profile.polygon(
            listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(40.0, 20.0), Vec2(20.0, 20.0), Vec2(20.0, 40.0), Vec2(0.0, 40.0)),
        )
        val solid = Solids.extrude(outline, Frame.WORLD, height, "plate").orThrow()
        val corner = solid.edges.single { it.midpoint == Vec3(20.0, 20.0, height / 2) }
        val rounded = Blends.fillet(solid, listOf(corner), radius, "round").orThrow()
        val rims = rounded.edges.filter { it.curve is Circle }
        return Blends.chamfer(rounded, rims, bevel, "bevel", chain = true).orThrow()
    }

    @Test
    fun aSmallerInsideRoundEndsOnTheSameCones() {
        val body = plate()
        val round = body.faces.single { it.surface is Cylinder }
        val changed = assertNotNull(Rounds.resizedAtTrims(body, setOf(round.name), reduced, Tolerance.DEFAULT))
        val made = assertNotNull(changed.faceCalled(round.name))
        assertNear(reduced, (made.surface as Cylinder).radius)
        assertEquals(body.edges.size + round.edges.size, changed.edges.size)
        assertEquals(body.faces.size, changed.faces.size)
        val ends = body.facesBeside(round).filter { it.surface is Cone }
        assertEquals(2, ends.size)
        ends.forEach { assertEquals(it.surface, changed.faceCalled(it.name)?.surface) }
        val rise = sqrt(radius * radius + (radius - reduced) * (radius - reduced)) - radius
        val corners = made.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }
        assertNear(bevel - rise, corners.minOf { it.z })
        assertNear(height - bevel + rise, corners.maxOf { it.z })
        val lost = checkedProperties(body).volume - checkedProperties(changed).volume
        val section = (radius * radius - reduced * reduced) * (1.0 - PI / 4.0)
        val full = height - 2 * bevel
        val highest = (sqrt(2.0) - 1.0) * (radius - reduced)
        assertTrue(lost in section * full..section * (full + 2 * highest))
        assertNull(RadiusSections(body, round, Tolerance.DEFAULT).resized(radius + bevel))
    }

    @Test
    fun theRoundReadsOnlyItsFourNeighbours() {
        val plate = plate()
        val round = plate.faces.single { it.surface is Cylinder }
        fun reads(count: Int): Int {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(-2.0, 2.0 * it, 0.0), "box$it") }
            val body = Body(plate.faces + others.flatMap { it.faces })
            var read = 0
            val change = RadiusSections(body, round, Tolerance.DEFAULT) { edge ->
                read++
                body.facesOn(edge)
            }
            val made = assertNotNull(change.resized(reduced))
            assertTrue(made.faceCalled(others.last().faces.last().name) === others.last().faces.last())
            return read
        }
        assertEquals(round.edges.size, reads(10))
        assertEquals(round.edges.size, reads(1000))
    }
}
