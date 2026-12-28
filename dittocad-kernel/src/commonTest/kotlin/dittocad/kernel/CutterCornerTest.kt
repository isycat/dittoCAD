package dittocad.kernel

import dittocad.kernel.blend.BlendCorner
import dittocad.kernel.blend.BlendWork
import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.LoftSection
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CutterCornerTest {
    private val block = box(40.0, 30.0, 20.0)
    private val upright = block.edges.filter { it.startVertex.position.z != it.endVertex.position.z }
    private val rounded = Blends.fillet(block, upright, 2.0, "upright").orThrow()
    private val top = FaceName("box.top")
    private val edges = rounded.faceNamed(top)!!.edges

    private fun chamfer(across: Double, down: Double): Body =
        Blends.chamfer(rounded, edges, across, "rim", second = down, along = setOf(top)).orThrow()

    @Test
    fun aWideCutClosesPartWayUpAndLeavesAnEdgeFromThereToTheTop() {
        val made = chamfer(4.0, 6.0)
        val tip = Vec3(2.0, 2.0, 17.0)
        val top = Vec3(4.0, 4.0, 20.0)
        val cones = made.faces.filter { it.surface is Cone }
        assertEquals(4, cones.size)
        cones.forEach { cone ->
            val base = cone.edges.single { it.curve is Circle }
            assertNear(2.0, (base.curve as Circle).radius)
            assertNear(14.0, base.midpoint.z)
            assertEquals(2, cone.edges.count { it.curve is Line })
        }
        val hasSeam = made.edges.any { edge ->
            val ends = listOf(edge.startVertex.position, edge.endVertex.position)
            ends.any { it.distanceTo(tip) < 1e-7 } && ends.any { it.distanceTo(top) < 1e-7 }
        }
        assertTrue(hasSeam)
        assertNear(square(4.0, 6.0) - (4 - PI) * 4 * (14.0 + 3.0 / 3), checkedProperties(made).volume)
    }

    @Test
    fun onlyTheDistanceAcrossTheTopDecidesWhetherTheArcCloses() {
        val short = chamfer(1.0, 4.0)
        val flush = chamfer(2.0, 4.0)
        assertEquals(4, short.faceNamed(top)!!.edges.count { it.curve is Circle })
        assertEquals(0, flush.faceNamed(top)!!.edges.count { it.curve is Circle })
        assertNear(square(1.0, 4.0) - (4 - PI) * (4 * 16.0 + 4 * 7.0 / 3), checkedProperties(short).volume)
        assertNear(square(2.0, 4.0) - (4 - PI) * 4 * (16.0 + 4.0 / 3), checkedProperties(flush).volume)
    }

    @Test
    fun aCutAcrossOneSideStopsAtTheLastRadiusOfEachArc() {
        val front = edges.filter { it.midpoint.y < 2.0 }
        val made = Blends.chamfer(rounded, front, 4.0, "rim").orThrow()
        val squareCut = 24_000.0 - 40 * 4 * 4 / 2
        val pair = (4 - PI) * 2
        val endFaces = made.faces.filter { it.edges.size == 3 && it.edges.all { edge -> edge.curve is Line } }
        assertEquals(2, endFaces.size)
        endFaces.forEach { face -> face.edges.forEach { assertNear(2.0, it.midpoint.y) } }
        val below = pair * (20.0 + 16.0)
        val above = pair * 2.0 / 3 + 2.0 * 8 / 6
        assertNear(squareCut - below - above, checkedProperties(made).volume)
    }

    @Test
    fun anUprightBetweenEquallyInclinedWallsKeepsItsAxis() {
        val low = LoftSection.Planar(Profile.rectangle(90.0, 60.0, Vec2(0.0, 0.0)), Frame.WORLD)
        val high = LoftSection.Planar(Profile.rectangle(78.0, 48.0, Vec2(6.0, 6.0)), Frame.WORLD.copy(origin = Vec3.Z * 24.0))
        val tapered = Solids.loft(listOf(low, high), "post").orThrow()
        val sides = tapered.edges.filter { it.startVertex.position.z != it.endVertex.position.z }
        val post = Blends.fillet(tapered, sides, 1.0, "upright").orThrow()
        val top = post.edges.filter { it.midpoint.z > 24.0 - 1e-7 }
        val made = Blends.chamfer(post, top, 3.0, "rim").orThrow()
        checkedProperties(made)
        val cones = made.faces.filter { it.surface is Cone }
        assertEquals(4, cones.size)
        cones.forEach { face ->
            val base = face.edges.single { it.curve is Circle }
            val stem = made.facesOn(base).single { it !== face }.surface as Cylinder
            val cone = face.surface as Cone
            assertNear(1.0, (base.curve as Circle).radius)
            assertNear(0.0, (stem.frame.z cross cone.frame.z).length)
            assertNear(0.0, stem.frame.offAxis(cone.frame.origin))
        }
    }

    @Test
    fun anEvenCutCarriesTheWholeArcForEachWidth() {
        for (width in listOf(1.0, 2.0, 4.0)) {
            val made = Blends.chamfer(rounded, edges, width, "rim", corner = BlendCorner.EVEN).orThrow()
            val arcs = made.faceNamed(top)!!.edges.mapNotNull { it.curve as? Circle }
            assertEquals(4, arcs.size)
            arcs.forEach { assertNear(2.0, it.radius) }
            assertNear(square(width, width) - (4 - PI) * 4 * 20.0, checkedProperties(made).volume)
        }
    }

    @Test
    fun findingTheSeamsOnlyLooksAtThePickedCorners() {
        fun turns(count: Int): Long {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(50.0, 2.0 * it, 0.0), "box$it") }
            val group = Body(rounded.faces + others.flatMap { it.faces })
            val before = BlendWork.turns
            val made = Blends.chamfer(group, edges, 4.0, "rim").orThrow()
            val distant = others.last().faces.last()
            assertSame(distant, made.faceCalled(distant.name))
            return BlendWork.turns - before
        }
        val count = turns(10)
        assertTrue(count > 0)
        assertEquals(count, turns(1000))
    }

    private fun square(across: Double, down: Double) = 24_000.0 - 70 * across * down + 4 * across * across * down / 3
}
