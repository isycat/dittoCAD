package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.FaceVanishing
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.WedgeDraft
import dittocad.kernel.construct.WedgeDraftWork
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Counted work and exact-shape checks for Finding #7 ([FaceVanishing.moved]) and Finding #3b
 * ([WedgeDraft.draftCurvedToPlane] inner-loop trimming).
 */
class FirstEditAndDraftWorkTest {
    private fun chamferedTopFrustum(): Pair<Body, Face> {
        val block = box(10.0, 10.0, 10.0)
        val top = block.faces.maxBy { it.bounds.center.z }
        val frustum = Blends.chamfer(block, top.edges, 2.0, "c").orThrow()
        val smallTop = frustum.faces.single { it.surface is Plane && it.bounds.maxZ > 9.9 && it.bounds.minZ > 9.9 }
        return frustum to smallTop
    }

    private fun coneFrustum(): Pair<Body, Face> {
        val profile = Profile(
            ProfileLoop.Path(
                Vec2(0.0, 0.0),
                listOf(
                    Segment.LineTo(Vec2(4.0, 0.0)),
                    Segment.LineTo(Vec2(1.0, 6.0)),
                    Segment.LineTo(Vec2(0.0, 6.0)),
                    Segment.LineTo(Vec2(0.0, 0.0)),
                ),
            ),
        )
        val cone = Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "k").orThrow()
        val tip = cone.faces.single { it.surface is Plane && it.bounds.center.z > 5.0 }
        return cone to tip
    }

    private fun curvedWallBlock(lowerHoles: Int): Pair<Body, Face> {
        val cyl = cylinder(40.0, 30.0, Frame.WORLD, "col")
        val clip = box(12.0, 20.0, 30.0, Vec3(30.0, -10.0, 0.0), "clip")
        val base = Booleans.intersect(cyl, clip, Tolerance.DEFAULT).orThrow()
        val drilled = (0 until lowerHoles).fold(base) { acc, i ->
            val z = 2.0 + 4.0 * (i + 0.5) / lowerHoles
            val hole = cylinder(0.3, 12.0, Frame(Vec3(32.0, 0.0, z), Vec3.Y, Vec3.Z), "h$i")
            Booleans.subtract(acc, hole, Tolerance.DEFAULT).orThrow()
        }
        val wall = drilled.faces.single { it.surface is Cylinder && it.forward && (it.surface as Cylinder).radius > 30.0 }
        return drilled to wall
    }

    @Test
    fun planarFrustumShortOfApexSkipsDeleteAndClosesPastApex() {
        val (frustum, top) = chamferedTopFrustum()
        val closings0 = MoveWork.closings
        val readings0 = RoundWork.readings

        assertNull(FaceVanishing.moved(frustum, top.name, 0.5, Tolerance.DEFAULT) { true })
        assertNull(FaceVanishing.moved(frustum, top.name, 2.5, Tolerance.DEFAULT) { true })
        assertEquals(0L, MoveWork.closings - closings0, "face proven open past distance never runs delete")
        assertEquals(0L, RoundWork.readings - readings0, "no full-body fillet scan on rejected face")

        val closed = assertNotNull(FaceVanishing.moved(frustum, top.name, 3.5, Tolerance.DEFAULT) { true })
        assertNear(frustum.properties.volume + 36.0, checkedProperties(closed).volume, what = "pyramid tip volume")
    }

    @Test
    fun coneTipShortOfApexSkipsDeleteAndPassesPreCheckPastApex() {
        val (cone, tip) = coneFrustum()
        val closings0 = MoveWork.closings

        assertNull(FaceVanishing.moved(cone, tip.name, 0.5, Tolerance.DEFAULT) { true })
        assertEquals(0L, MoveWork.closings - closings0, "cone tip short of apex skips delete")

        // Past the cone's apex (z = 8.0, distance 2.0 above z = 6.0), the pre-check admits the delete attempt.
        FaceVanishing.moved(cone, tip.name, 2.5, Tolerance.DEFAULT) { true }
        assertTrue(MoveWork.closings - closings0 > 0L, "cone tip past apex reaches Heals.deleteFaces")
    }

    @Test
    fun concaveBoreShortOfRadiusSkipsDelete() {
        val boreFrame = Frame(Vec3(10.0, 10.0, -1.0), Vec3.X, Vec3.Y)
        val block = Booleans.subtract(box(20.0, 20.0, 10.0), cylinder(4.0, 12.0, boreFrame, "hole"), Tolerance.DEFAULT).orThrow()
        val bore = block.faces.single { it.surface is Cylinder && !it.forward }
        val closings0 = MoveWork.closings
        val readings0 = RoundWork.readings

        assertNull(FaceVanishing.moved(block, bore.name, 0.5, Tolerance.DEFAULT) { true })
        assertEquals(0L, MoveWork.closings - closings0, "concave bore short of its radius skips delete")
        assertEquals(0L, RoundWork.readings - readings0, "no full-body fillet scan on rejected bore")
    }

    @Test
    fun faceVanishingPreCheckDoesNotGrowWithUnrelatedBodies() {
        val (frustum, top) = chamferedTopFrustum()
        val work = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + 3.0 * it), "far$it").faces }
            val combined = Body(frustum.faces + far)
            val closings0 = MoveWork.closings
            val readings0 = RoundWork.readings
            val booleans0 = BooleanWork.runs
            assertNull(FaceVanishing.moved(combined, top.name, 0.5, Tolerance.DEFAULT) { true })
            Triple(MoveWork.closings - closings0, RoundWork.readings - readings0, BooleanWork.runs - booleans0)
        }
        assertEquals(Triple(0L, 0L, 0L), work.first())
        assertEquals(work.first(), work.last(), "work stays zero among 10 and 1,000 unrelated bodies")
    }

    @Test
    fun curvedToPlaneHalfDropsDiscardedInnerLoopsWithIdenticalShape() {
        val (plain, plainWall) = curvedWallBlock(0)
        val tilt = Vec3(0.9659258262890683, 0.0, 0.25881904510252074)
        val cutPlane = Plane(Frame.fromZ(Vec3(39.5, 0.0, 24.0), tilt))
        val dists = 2.5 to 2.2
        val span = 40.0
        val plainCut = assertNotNull(
            WedgeDraft(plain, plainWall, cutPlane, targetForward = true, Tolerance.DEFAULT)
                .curvedToPlaneHalf(plain, cutPlane, dists, span, out = false),
        )
        val plainTaken = plain.properties.volume - checkedProperties(plainCut).volume
        assertTrue(plainTaken > 1.0, "upper bevel takes material off the curved wall")

        val pairs = listOf(2, 6).map { count ->
            val (holed, wall) = curvedWallBlock(count)
            val dropped0 = WedgeDraftWork.droppedInnerLoops
            val pairs0 = BooleanWork.pairs
            val cut = assertNotNull(
                WedgeDraft(holed, wall, cutPlane, targetForward = true, Tolerance.DEFAULT)
                    .curvedToPlaneHalf(holed, cutPlane, dists, span, out = false),
            )
            val dropped = WedgeDraftWork.droppedInnerLoops - dropped0
            val usedPairs = BooleanWork.pairs - pairs0
            assertEquals(count.toLong(), dropped, "every lower inner loop on the discarded half is dropped")
            assertNear(plainTaken, holed.properties.volume - checkedProperties(cut).volume, 1e-6, "identical cut volume")
            usedPairs
        }
        assertEquals(pairs.first(), pairs.last(), "Boolean face pairs do not grow with discarded inner loops")
    }
}
