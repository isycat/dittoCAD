package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.facesMeasured
import dittocad.kernel.construct.FaceRefit
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.atan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class FaceRefitTest {
    private val fit = Tolerance.DEFAULT
    private val top = FaceName("box.top")
    private val sides = setOf(FaceName("box.side0"), FaceName("box.side1"))

    private fun box() = Solids.box(Vec3(6.0, 5.0, 4.0), "box").orThrow()

    private fun samePart(expected: Body, actual: Body) {
        assertEquals(expected.faces.map { it.name }, actual.faces.map { it.name })
        assertEquals(expected.properties.volume, actual.properties.volume, fit.linear)
        expected.faces.zip(actual.faces).forEach { (was, now) ->
            assertEquals(was.forward, now.forward)
            assertEquals(was.surface, now.surface)
            assertEquals(was.loops.map { it.coedges.size }, now.loops.map { it.coedges.size })
            was.edges.zip(now.edges).forEach { (a, b) ->
                assertTrue(a.midpoint.distanceTo(b.midpoint) <= fit.linear)
            }
        }
    }

    @Test
    fun eachWallKeepsItsTranslatedFrameUntilThePullChangesSign() {
        val stock = box()
        stock.faces.forEach { face ->
            val normal = face.normalAt((face.surface as Plane).frame.origin)
            fun moved(distance: Double) = Shells.shiftFace(stock, face.name, normal * distance, fit).orThrow()
            val recipe = assertNotNull(FaceRefit.shift(stock, moved(0.25), face.name, 0.25, fit))
            samePart(moved(0.5), assertNotNull(recipe.at(0.5)))
            assertNull(recipe.at(-0.5))
        }
    }

    private fun splineBox(): Body {
        val stock = box()
        val knots = listOf(0.0, 0.0, 1.0, 1.0)
        val grid = listOf(Vec3.ZERO, Vec3.X * 6.0).map { listOf(it, it + Vec3.Z * 4.0) }
        val sheet = BSplineSurface(1, 1, knots, knots, grid)
        val wall = stock.faces.single { (it.normalAt(Vec3.ZERO) dot Vec3.Y) < 0.0 }
        return Body(stock.faces.map { if (it === wall) Face(sheet, true, it.loops, it.name) else it })
    }

    @Test
    fun aSplineWallCanRunOnToTheNextPositionOfTheTop() {
        val body = splineBox()
        val wall = body.faces.single { it.surface is BSplineSurface }
        fun moved(by: Double) = Shells.shiftFace(body, top, Vec3.Z * by, fit).orThrow()
        val first = moved(0.25)
        val recipe = assertNotNull(FaceRefit.shift(body, first, top, 0.25, fit))
        val next = moved(0.5)
        assertTrue(recipe.agrees(0.5, next))
        assertFalse(recipe.agrees(0.5, moved(0.75)))
        val before = facesMeasured
        val preview = assertNotNull(recipe.at(0.75))
        assertEquals(before, facesMeasured)
        val expected = moved(0.75)
        assertEquals(142.5, checkedProperties(preview).volume, fit.linear)
        assertEquals(expected.properties.area, preview.properties.area, fit.linear)
        assertEquals(expected.faces.map { it.name }, preview.faces.map { it.name })
        assertTrue(first.faceNamed(wall.name)?.surface != preview.faceNamed(wall.name)?.surface)
    }

    @Test
    fun aShiftBesideUnrelatedSplineHolesStaysOnTheFullRoute() {
        val counts = listOf(10, 1_000).map { count ->
            val length = 2.0 * count
            val holes = List(count) { ProfileLoop.Round(Vec2(2.0 * it + 1.0, 2.0), 0.5) }
            val outline = Profile.rectangle(length, 4.0).outer
            val plate = Solids.extrude(Profile(outline, holes), Frame.WORLD, 1.0, "plate").orThrow()
            val knots = listOf(0.0, 0.0, 1.0, 1.0)
            val grid = listOf(Vec3.Z, Vec3.Z + Vec3.X * length).map { listOf(it, it + Vec3.Y * 4.0) }
            val sheet = BSplineSurface(1, 1, knots, knots, grid)
            val top = plate.faces.single { it.bounds.center.z == 1.0 }
            val body = Body(plate.faces.map { if (it === top) Face(sheet, true, it.loops, it.name) else it })
            val wall = body.faces.single { it.bounds.center.x == 0.0 }
            val made = Shells.shiftFace(body, wall.name, Vec3.X * 0.25, fit).orThrow()
            val before = work()
            val measured = facesMeasured
            assertNull(FaceRefit.shift(body, made, wall.name, -0.25, fit))
            assertEquals(measured, facesMeasured)
            work().zip(before) { now, was -> now - was }
        }
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun eachValueUsesTheOriginalSurfaces() {
        val body = box()
        fun moved(by: Double) = Shells.moveFace(body, top, by, fit).orThrow()
        fun drafted(angle: Double) = Shells.draft(body, sides, angle, Frame.WORLD, fit).orThrow()
        val move = assertNotNull(FaceRefit.move(body, moved(0.5), top, 0.5, fit))
        val draft = assertNotNull(FaceRefit.draft(body, drafted(atan(0.1)), sides, atan(0.1), Frame.WORLD, fit))
        for (index in 1..10) {
            val value = index / 50.0
            samePart(moved(value), assertNotNull(move.at(value)))
            samePart(drafted(atan(value)), assertNotNull(draft.at(atan(value))))
        }
        assertSame(body, move.at(0.0))
        assertSame(body, draft.at(0.0))
    }

    @Test
    fun aFullResultNeedsNoRecordOfWhichFacesItReplaced() {
        val stock = box()
        fun moved(by: Double) = Shells.moveFace(stock, top, by, fit).orThrow()
        val full = Body(moved(0.5).faces)
        assertNull(full.descent)
        val move = assertNotNull(FaceRefit.move(stock, full, top, 0.5, fit))
        assertSame(full, move.at(0.5))
        samePart(moved(0.75), assertNotNull(move.at(0.75)))
        val angle = atan(0.1)
        fun drafted(by: Double) = Shells.draft(stock, sides, by, Frame.WORLD, fit).orThrow()
        val bare = Body(drafted(angle).faces)
        val draft = assertNotNull(FaceRefit.draft(stock, bare, sides, angle, Frame.WORLD, fit))
        samePart(drafted(atan(0.2)), assertNotNull(draft.at(atan(0.2))))
    }

    @Test
    fun aWallPastAStepUsesTheNewLayoutOnlyWhileAdvancing() {
        val outline = Profile.polygon(
            listOf(Vec2(0.0, 0.0), Vec2(6.0, 0.0), Vec2(6.0, 3.0), Vec2(4.0, 3.0), Vec2(4.0, 5.0), Vec2(0.0, 5.0)),
        )
        val body = Solids.extrude(outline, Frame.WORLD, 3.0, "angle").orThrow()
        val wall = FaceName("angle.side1")
        fun shifted(by: Double) = Shells.shiftFace(body, wall, Vec3.X * by, fit).orThrow()
        val full = shifted(-2.25)
        assertEquals(8, body.faces.size)
        assertEquals(6, full.faces.size)
        val recipe = assertNotNull(FaceRefit.shift(body, full, wall, -2.25, fit))
        samePart(shifted(-2.5), assertNotNull(recipe.at(-2.5)))
        assertNull(recipe.at(-2.125))
        assertNull(recipe.at(-0.5))
        assertEquals(73.5, shifted(-0.5).properties.volume, fit.linear)
        val cut = Shells.moveFace(body, wall, -2.25, fit).orThrow()
        val offset = assertNotNull(FaceRefit.move(body, cut, wall, -2.25, fit))
        val preview = assertNotNull(offset.at(-2.5))
        val expected = Shells.moveFace(body, wall, -2.5, fit).orThrow()
        assertEquals(expected.properties.volume, preview.properties.volume, fit.linear)
        assertEquals(expected.faces.map { it.name to it.origins }, preview.faces.map { it.name to it.origins })
        assertEquals(expected.vertices.map { it.position }.toSet(), preview.vertices.map { it.position }.toSet())
        assertNull(offset.at(-0.5))
    }

    @Test
    fun aDifferentSeedOrALostFaceEndsThePreview() {
        val body = box()
        val made = Shells.moveFace(body, top, 0.5, fit).orThrow()
        val taller = Solids.box(Vec3(6.0, 5.0, 5.0), "box").orThrow()
        assertNull(FaceRefit.move(taller, made, top, 0.5, fit))
        assertNull(FaceRefit.move(body, made, top, 1.0, fit))
        assertNull(FaceRefit.move(body, made, sides.first(), 0.5, fit))
        val move = assertNotNull(FaceRefit.move(body, made, top, 0.5, fit))
        assertNull(move.at(-4.0))
        assertNull(move.at(-5.0))
        assertNull(move.at(Double.NaN))
        val angle = atan(0.1)
        val drafted = Shells.draft(body, sides, angle, Frame.WORLD, fit).orThrow()
        val draft = assertNotNull(FaceRefit.draft(body, drafted, sides, angle, Frame.WORLD, fit))
        assertNull(draft.at(-angle))
        assertNull(draft.at(PI / 2))
    }

    @Test
    fun aPlaneMayBeWrittenInAnotherFrameWithinThePartsPrecision() {
        val stock = box()
        fun moved(by: Double) = Shells.moveFace(stock, top, by, fit).orThrow()
        val made = moved(0.5)
        fun framed(error: Double, reversed: Boolean = false) = Body(
            made.faces.map { face ->
                val plane = face.surface as Plane
                val frame = plane.frame
                val picked = face.name == top
                val origin = frame.origin + frame.x + frame.z * if (picked) error else 0.0
                val x = if (picked) (frame.x + frame.z * (fit.angular / 2)).normalized() else frame.x
                val surface = Plane(Frame(origin, x, frame.y))
                Face(surface, if (picked && reversed) !face.forward else face.forward, face.loops, face.name, face.origins)
            },
        )
        val move = assertNotNull(FaceRefit.move(stock, framed(fit.linear / 2), top, 0.5, fit))
        val next = assertNotNull(move.at(0.75))
        val expected = moved(0.75)
        assertEquals(expected.properties.volume, next.properties.volume, fit.linear)
        assertEquals(expected.faces.map { it.name }, next.faces.map { it.name })
        assertEquals(expected.faceCalled(top)?.surface, next.faceCalled(top)?.surface)
        assertNull(FaceRefit.move(stock, framed(fit.linear * 2), top, 0.5, fit))
        assertNull(FaceRefit.move(stock, framed(0.0, reversed = true), top, 0.5, fit))
    }

    private fun splitWall(): Body {
        val outline = Profile.polygon(
            listOf(Vec2(0.0, 0.0), Vec2(6.0, 0.0), Vec2(6.0, 5.0), Vec2(3.0, 5.0), Vec2(0.0, 5.0)),
        )
        return Solids.extrude(outline, Frame.WORLD, 4.0, "wall").orThrow()
    }

    @Test
    fun aStepWallMustHoldStillAcrossTwoDifferentPulls() {
        val stock = splitWall()
        val face = FaceName("wall.side2")
        fun moved(by: Double) = Shells.shiftFace(stock, face, Vec3.Y * by, fit).orThrow()
        for (sign in listOf(1.0, -1.0)) {
            val first = moved(sign * 0.25)
            val second = moved(sign * 0.5)
            assertEquals(stock.faces.size + 1, second.faces.size)
            val move = assertNotNull(FaceRefit.shift(stock, first, face, sign * 0.25, fit))
            assertTrue(move.agrees(sign * 0.5, second))
            val next = assertNotNull(move.at(sign * 0.75))
            val expected = moved(sign * 0.75)
            assertEquals(expected.properties.volume, next.properties.volume, fit.linear)
            assertEquals(expected.faces.map { it.name to it.origins }, next.faces.map { it.name to it.origins })
            assertEquals(expected.vertices.map { it.position }.toSet(), next.vertices.map { it.position }.toSet())
            assertNull(move.at(sign * 0.125))
        }
    }

    @Test
    fun aMovingSupportCannotBeKeptEvenWhenItsNameStays() {
        val stock = box()
        val first = Solids.box(Vec3(6.5, 5.0, 4.25), "box").orThrow()
        val second = Solids.box(Vec3(7.0, 5.0, 4.5), "box").orThrow()
        val move = assertNotNull(FaceRefit.move(stock, first, top, 0.25, fit))
        assertFalse(move.agrees(0.5, second))
    }

    @Test
    fun aDraftKeepsOnlyTheOriginalSupportSurfaces() {
        val stock = box()
        val angle = atan(0.1)
        val drafted = Shells.draft(stock, sides, angle, Frame.WORLD, fit).orThrow()
        val rewritten = Body(
            drafted.faces.map { face ->
                if (face.name != top) return@map face
                val frame = (face.surface as Plane).frame
                Face(Plane(frame.copy(origin = frame.origin + frame.x)), face.forward, face.loops, face.name, face.origins)
            },
        )
        assertNull(FaceRefit.draft(stock, rewritten, sides, angle, Frame.WORLD, fit))
    }

    @Test
    fun aCylinderCanBeCheckedAgainstItsSecondFullOffset() {
        val drum = Solids.cylinder(2.0, 4.0, "drum").orThrow()
        val wall = FaceName("drum.side0")
        val larger = Shells.moveFace(drum, wall, 0.5, fit).orThrow()
        val recipe = assertNotNull(FaceRefit.move(drum, larger, wall, 0.5, fit))
        val next = Shells.moveFace(drum, wall, 0.75, fit).orThrow()
        assertTrue(recipe.agrees(0.75, next))
        assertFalse(recipe.agrees(0.75, larger))
        samePart(Shells.moveFace(drum, wall, 1.0, fit).orThrow(), assertNotNull(recipe.at(1.0)))
    }

    @Test
    fun aSideBoxMayOverlapAnotherSolidAwayFromTheMovingPlane() {
        val profile = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(6.0, 0.0), Vec2(0.0, 6.0)))
        val wedge = Solids.extrude(profile, Frame.WORLD, 4.0, "wedge").orThrow()
        val at = Frame(Vec3(4.0, 4.0, 1.0), Vec3.X, Vec3.Y)
        val other = Solids.box(Vec3(1.0, 1.0, 1.0), "other", at).orThrow()
        val stock = Body(wedge.faces + other.faces)
        val pick = FaceName("wedge.top")
        fun moved(by: Double) = Shells.moveFace(stock, pick, by, fit).orThrow()
        val move = assertNotNull(FaceRefit.move(stock, moved(0.5), pick, 0.5, fit))
        samePart(moved(0.75), assertNotNull(move.at(0.75)))
    }

    @Test
    fun aWallCannotCrossTheCrownOfACircularEdge() {
        val start = Vec3(1.0, 2.5, 2.0)
        for (at in listOf(Frame(start, -Vec3.Z, Vec3.Y), Frame(start, Vec3.Y, Vec3.Z))) {
            val cavity = Solids.cylinder(0.75, 4.0, "drill", at).orThrow()
            val stock = Booleans.subtract(box(), cavity, fit).orThrow()
            val made = Shells.moveFace(stock, top, -0.25, fit).orThrow()
            val move = assertNotNull(FaceRefit.move(stock, made, top, -0.25, fit))
            assertNotNull(move.at(-1.0))
            assertNull(move.at(-1.5))
        }
    }

    @Test
    fun aClosedChannelCanCrossOnlyOneEndOfTheWall() {
        val profile = Profile.polygon(
            listOf(Vec2(0.0, 0.0), Vec2(10.0, 0.0), Vec2(10.0, 4.0), Vec2(6.0, 4.0), Vec2(6.0, 10.0), Vec2(0.0, 10.0)),
        )
        val angle = Solids.extrude(profile, Frame.WORLD, 10.0, "angle").orThrow()
        val at = Frame(Vec3(3.6, 5.4, 4.0), (Vec3.X - Vec3.Y).normalized(), (Vec3.X + Vec3.Y).normalized())
        val channel = Solids.box(Vec3(6.22, 0.4, 2.0), "channel", at).orThrow()
        val stock = Booleans.subtract(angle, channel, fit).orThrow()
        val wall = FaceName("angle.side3")
        val made = Shells.moveFace(stock, wall, -0.5, fit).orThrow()
        val move = assertNotNull(FaceRefit.move(stock, made, wall, -0.5, fit))
        val start = Shells.moveFace(stock, wall, -0.125, fit).orThrow()
        val clear = assertNotNull(FaceRefit.move(stock, start, wall, -0.125, fit))
        assertNotNull(clear.at(-0.25))
        assertNull(clear.at(-0.75))
        assertNull(move.at(-1.0))
        assertNull(move.at(-1.5))
    }

    @Test
    fun aWallCannotSkipACavityWithNoEdges() {
        val ball = Sphere(Frame(Vec3(2.0, 2.0, 2.0), Vec3.X, Vec3.Y), 0.5)
        val stock = Body(box().faces + Face(ball, false, emptyList(), FaceName("cavity")))
        val made = Shells.moveFace(stock, top, -0.25, fit).orThrow()
        val move = assertNotNull(FaceRefit.move(stock, made, top, -0.25, fit))
        assertNotNull(move.at(-1.0))
        assertNull(move.at(-3.0))
    }

    @Test
    fun aWallCannotPassThroughASealedCavity() {
        val pocket = Solids.box(Vec3(2.0, 2.0, 1.0), "pocket", Frame(Vec3(2.0, 1.0, 2.0), Vec3.X, Vec3.Y)).orThrow()
        val stock = Booleans.subtract(box(), pocket, fit).orThrow()
        val made = Shells.moveFace(stock, top, -0.25, fit).orThrow()
        val move = assertNotNull(FaceRefit.move(stock, made, top, -0.25, fit))
        assertNotNull(move.at(-0.5))
        assertNull(move.at(-1.5))
        assertNull(move.at(-2.5))
    }

    @Test
    fun unrelatedBoxesAddNoSurfacesEdgesCornersCutsOrRegionSearches() {
        val counts = listOf(10, 1_000).map { count ->
            val other = (1..count).flatMap { index ->
                val at = Frame(Vec3(10.0 * index, 0.0, 0.0), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "other$index", at).orThrow().faces
            }
            val body = Body(box().faces + other)
            val moved = Shells.moveFace(body, top, 0.5, fit).orThrow()
            val angle = atan(0.1)
            val drafted = Shells.draft(body, sides, angle, Frame.WORLD, fit).orThrow()
            val shifted = Shells.shiftFace(body, top, Vec3.Z * 0.5, fit).orThrow()
            val split = Body(splitWall().faces + other)
            val pick = FaceName("wall.side2")
            val first = Shells.shiftFace(split, pick, Vec3.Y * 0.25, fit).orThrow()
            val second = Shells.shiftFace(split, pick, Vec3.Y * 0.5, fit).orThrow()
            val spline = Body(splineBox().faces + other)
            val low = Shells.shiftFace(spline, top, Vec3.Z * 0.25, fit).orThrow()
            val high = Shells.shiftFace(spline, top, Vec3.Z * 0.5, fit).orThrow()
            val before = work()
            val extend = assertNotNull(FaceRefit.shift(spline, low, top, 0.25, fit))
            assertTrue(extend.agrees(0.5, high))
            val taller = assertNotNull(extend.at(0.75))
            val paired = assertNotNull(FaceRefit.shift(split, first, pick, 0.25, fit))
            assertTrue(paired.agrees(0.5, second))
            val stepped = assertNotNull(paired.at(0.75))
            val shift = assertNotNull(FaceRefit.shift(body, shifted, top, 0.5, fit))
            val lifted = assertNotNull(shift.at(0.6))
            val move = assertNotNull(FaceRefit.move(body, moved, top, 0.5, fit))
            val draft = assertNotNull(FaceRefit.draft(body, drafted, sides, angle, Frame.WORLD, fit))
            val next = assertNotNull(move.at(0.4))
            val leaned = assertNotNull(draft.at(atan(0.12)))
            val delta = work().zip(before) { now, was -> now - was }
            assertSame(other.last(), taller.faces.last())
            assertSame(other.last(), stepped.faceCalled(other.last().name))
            assertSame(other.last(), lifted.faces.last())
            assertSame(other.last(), next.faces.last())
            assertSame(other.last(), leaned.faces.last())
            assertTrue(delta.take(3).all { it > 0L })
            assertTrue(delta.drop(3).all { it == 0L })
            delta
        }
        assertEquals(counts.first(), counts.last())
    }

    private fun work() = listOf(MoveWork.surfacesRead, MoveWork.edgesRead, MoveWork.cornersRead, Booleans.runs, TracingWork.cells)
}
