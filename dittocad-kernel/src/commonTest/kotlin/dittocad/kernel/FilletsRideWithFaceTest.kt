package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.area
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.RiddenSweep
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.runsAlong
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The flat top of a bar moved with the fillet along its edge by the one volume they sweep: never parted from it by a step. */
class FilletsRideWithFaceTest {
    /** A bar [LONG] long, [HIGH] high and [WIDE] wide at its foot, its far side leaning in by [lean], [rounded] along that side's top. */
    private fun bar(lean: Double, rounded: Boolean = true, inset: Double = 0.0): Body {
        val section = listOf(Vec2(0.0, 0.0), Vec2(WIDE, 0.0), Vec2(WIDE - lean, HIGH), Vec2(inset, HIGH))
        val sharp = Solids.extrude(Profile.polygon(section), Frame(Vec3.ZERO, Vec3.X, Vec3.Y), LONG, "bar").orThrow()
        val edge = sharp.edges.single { it.midpoint.distanceTo(Vec3(WIDE - lean, HIGH, LONG / 2)) < 1e-9 }
        return if (rounded) Blends.fillet(sharp, listOf(edge), RADIUS, "edge").orThrow() else sharp
    }

    private fun Body.top(): Face = faces.single { face -> face.edges.all { abs(it.midpoint.y - HIGH) < 1e-9 } }

    private fun Body.fillet(): Face = faces.single { it.surface is Cylinder }

    private fun moved(body: Body, by: Double): Body? = RiddenSweep(body, body.top(), Vec3.Y * by, Tolerance.DEFAULT).moved()

    /** Moved [by], the bar gains or loses the strip between its walls, and its fillet runs smoothly into the same two faces. */
    private fun rides(lean: Double, by: Double) {
        val body = bar(lean)
        val made = assertNotNull(moved(body, by))
        assertTrue(BodyCheck.findings(made).isEmpty())
        val width = WIDE - lean - lean * by / HIGH / 2
        assertEquals(width * by * LONG, made.properties.volume - body.properties.volume, 1e-6)
        assertEquals(body.faces.map { it.name }.toSet(), made.faces.map { it.name }.toSet())
        val round = made.fillet()
        assertEquals(body.fillet().name, round.name)
        assertEquals(RADIUS, (round.surface as Cylinder).radius, 1e-9)
        val smooth = round.edges.count { edge ->
            val beside = made.facesOn(edge).single { it !== round }
            round.normalAt(edge.midpoint).distanceTo(beside.normalAt(edge.midpoint)) < 1e-6
        }
        assertEquals(2, smooth, "edges the fillet runs smoothly over")
    }

    @Test
    fun aFilletOnAnUprightWallGoesWholeWithTheTop() = listOf(STEP, -STEP).forEach { rides(0.0, it) }

    @Test
    fun aFilletOnASlantedWallIsRolledAnewWhereTheTopGoes() = listOf(STEP, -STEP).forEach { rides(LEAN, it) }

    @Test
    fun aTopPushedToTheFootOrPastItIsLeftToTheOtherWays() =
        listOf(0.0, LEAN).forEach { lean -> listOf(-HIGH, -2 * HIGH).forEach { assertNull(moved(bar(lean), it)) } }

    @Test
    fun aTopWithNoFilletIsLeftToTheOtherWays() = assertNull(moved(bar(LEAN, rounded = false), STEP))

    /** The end the chamfer runs into leans, so it stays: a step rises there, and the chamfer beside the top keeps its size. */
    @Test
    fun aChamferRidesThoughTheEndItRunsIntoStays() {
        val whole = bar(0.0)
        val rim = whole.edges.single { it.midpoint.distanceTo(Vec3(0.0, HIGH, LONG / 2)) < 1e-9 }
        val beveled = Blends.chamfer(whole, listOf(rim), BEVEL, "bevel").orThrow()
        val past = listOf(Vec2(LONG + LEAN / 10, -1.0), Vec2(LONG + 1, -1.0), Vec2(LONG + 1, HIGH + 1), Vec2(LONG - LEAN * 1.1, HIGH + 1))
        val wedge = Solids.extrude(Profile.polygon(past), Frame(Vec3.X * (WIDE + 1), Vec3.Z, Vec3.Y), WIDE + 2, "wedge").orThrow()
        val body = Booleans.subtract(beveled, wedge).orThrow()
        val made = assertNotNull(moved(body, STEP))
        assertTrue(BodyCheck.findings(made).isEmpty())
        val bevels = { solid: Body ->
            solid.faces.filter { it.surface is Plane && abs(it.normalAt(it.edges.first().midpoint).x + sqrt(0.5)) < 1e-9 }
        }
        assertEquals(bevels(body).single().area(), bevels(made).single().area(), 1e-9)
        assertEquals(body.fillet().area(), made.fillet().area(), 1e-9)
        assertEquals(body.faces.size + 3, made.faces.size, "a step each for the top, its fillet and the chamfer, at the end that leans")
    }

    /** A leaning wall that only the chamfer meets runs on up to it: a step there would lean against the wall at a shallow edge. */
    @Test
    fun aWallOnlyTheChamferMeetsRunsOn() {
        val whole = bar(0.0)
        val rim = whole.edges.single { it.midpoint.distanceTo(Vec3(0.0, HIGH, LONG / 2)) < 1e-9 }
        val beveled = Blends.chamfer(whole, listOf(rim), BEVEL, "bevel").orThrow()
        val past = listOf(Vec2(LONG - 3.0, -1.0), Vec2(LONG + 1, -1.0), Vec2(LONG + 1, HIGH + 1), Vec2(LONG - 4.0, HIGH + 1))
        val corner = Solids.extrude(Profile.polygon(past), Frame(Vec3.X * (BEVEL * 0.7), Vec3.Z, Vec3.Y), BEVEL, "corner").orThrow()
        val body = Booleans.subtract(beveled, corner).orThrow()
        val made = assertNotNull(moved(body, STEP))
        assertTrue(BodyCheck.findings(made).isEmpty())
        assertEquals(body.faces.map { it.name }.toSet(), made.faces.map { it.name }.toSet())
    }

    /** A leaning wall whose top edge a notch parts in two runs on along both: a step there would lean against it at a shallow edge. */
    @Test
    fun aWallMetAlongTwoEdgesRunsOn() {
        val outline = listOf(Vec2(-1.0, LONG / 3), Vec2(2.0, LONG / 3), Vec2(2.0, LONG / 2), Vec2(-1.0, LONG / 2))
        val past = Frame(Vec3.Y * (HIGH + 1.0), Vec3.X, Vec3.Z)
        val notch = Solids.extrude(Profile.polygon(outline), past, 2.0, "notch").orThrow()
        val body = Booleans.subtract(bar(0.0, inset = 0.1), notch).orThrow()
        val top = body.top()
        val beside = top.edges.flatMap(body::facesOn).map { it.name }
        val wall = body.faces.single { face -> face.name != top.name && beside.count { it == face.name } == 2 }
        val made = assertNotNull(moved(body, STEP))
        assertTrue(BodyCheck.findings(made).isEmpty())
        assertEquals(body.faces.map { it.name }.toSet(), made.faces.map { it.name }.toSet())
        assertEquals(wall.surface, made.faces.single { it.name == wall.name }.surface)
    }

    /** A shaft cut down to a floor, a fillet along its foot and one chamfer round the floor, the fillet and the wall. */
    @Test
    fun aChamferRidesWhereItBendsAlongTheFillet() {
        val shaft = Solids.cylinder(WIDE, HIGH, "shaft", Frame.fromZ(Vec3.ZERO, Vec3.Y)).orThrow()
        val block = listOf(Vec2(0.0, HIGH / 2), Vec2(2 * WIDE, HIGH / 2), Vec2(2 * WIDE, 2 * HIGH), Vec2(0.0, 2 * HIGH))
        val room = Solids.extrude(Profile.polygon(block), Frame(Vec3.Z * (-2 * WIDE), Vec3.X, Vec3.Y), 4 * WIDE, "room").orThrow()
        val stepped = Booleans.subtract(shaft, room).orThrow()
        val foot = stepped.edges.single { it.midpoint.distanceTo(Vec3(0.0, HIGH / 2, 0.0)) < 1e-9 }
        val filleted = Blends.fillet(stepped, listOf(foot), RADIUS, "foot").orThrow()
        val floor = { solid: Body ->
            solid.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).y > 0.9 && it.bounds.center.x > 1.0 }
        }
        val rim = floor(filleted).edges.single { it.curve is Circle }
        val body = Blends.chamfer(filleted, listOf(rim), BEVEL / 2, "bevel", chain = true).orThrow()
        assertTrue(body.faces.any { it.surface is Ruled }, "the chamfer bends along the fillet")
        val made = assertNotNull(RiddenSweep(body, floor(body), Vec3.Y * STEP, Tolerance.DEFAULT).moved())
        assertTrue(BodyCheck.findings(made).isEmpty())
        // The chamfer up the wall's sides, which ends at the top, is the wall's and grows shorter.
        val slanted = { solid: Body ->
            solid.faces.filter { (it.surface is Cone || it.surface is Ruled) && it.bounds.max.y < HIGH - BEVEL }.map { it.area() }.sorted()
        }
        assertEquals(slanted(body).size, slanted(made).size)
        slanted(body).zip(slanted(made)).forEach { (was, now) -> assertEquals(was, now, 1e-6) }
        assertEquals(body.faces.size, made.faces.size)
    }

    /** A file may draw a wall's edge off it by more than the tolerance, and the wall runs on along the move all the same. */
    @Test
    fun aWallRunsAlongTheMoveThoughItsEdgeLiesOffIt() {
        val wall = Cylinder(Frame.WORLD, WIDE)
        val off = Vec3(WIDE + 3e-7, 0.0, 0.0)
        assertTrue(wall.runsAlong(Vec3.Z * LONG, Tolerance.DEFAULT, off))
        assertFalse(wall.runsAlong(Vec3.X * LONG, Tolerance.DEFAULT, off))
    }

    @Test
    fun aLaterFilletStillFindsTheEdgeWhereTheTopRunsUpAnInclinedSide() {
        val body = bar(0.0, inset = LEAN)
        val top = body.top()
        val at = Vec3(LEAN, HIGH, LONG / 2)
        val edge = top.edges.single { it.midpoint.distanceTo(at) < Tolerance.DEFAULT.linear }
        val side = body.facesOn(edge).single { it !== top }
        val raised = assertNotNull(moved(body, STEP))
        val rim = Blends.edgesBetween(raised, top.name, side.name).single()
        assertNear(Vec3(LEAN * (HIGH + STEP) / HIGH, HIGH + STEP, LONG / 2), rim.midpoint)
        val next = Blends.filletMade(raised, listOf(rim), STEP / 2, "rim").orThrow()
        assertTrue(BodyCheck.findings(next).isEmpty())
        assertTrue(next.properties.volume < raised.properties.volume)
    }

    private companion object {
        const val BEVEL = 1.0
        const val WIDE = 20.0
        const val HIGH = 10.0
        const val LONG = 30.0
        const val LEAN = 4.0
        const val RADIUS = 1.0
        const val STEP = 0.5
    }
}
