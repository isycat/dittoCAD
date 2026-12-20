package dittocad.kernel

import dittocad.kernel.blend.RootFillet
import dittocad.kernel.blend.RootPocket
import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.facesMeeting
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class RootFilletTest {
    private val radius = 0.5
    private val height = 0.1
    private val depth = sqrt(height * (2 * radius - height))
    private val tolerance = Tolerance.DEFAULT
    private val at = Vec3(3.0, 2.0, 1.0)

    private fun box(width: Double, length: Double, height: Double, origin: Vec3, name: String): Body =
        Solids.box(Vec3(width, length, height), name, Frame.WORLD.copy(origin = origin)).orThrow()

    private fun rib(): Body {
        val stock = box(6.0, 6.0, 1.0, Vec3.ZERO, "stock")
        val rib = box(2.0, 2.0, height, Vec3(2.0, 2.0, 1.0), "rib")
        return Booleans.union(stock, rib).orThrow()
    }

    private fun pocket(): Body {
        val stock = box(6.0, 6.0, 1.0 + height, Vec3.ZERO, "stock")
        val slot = box(2.0, 2.0, 1.0, Vec3(2.0, 2.0, 1.0), "slot")
        return Booleans.subtract(stock, slot).orThrow()
    }

    private fun corner(): Body {
        val stock = box(6.0, 6.0, 1.0, Vec3.ZERO, "stock")
        val profile = Profile.polygon(listOf(Vec2(2.9, 2.0), Vec2(3.1, 2.0), Vec2(4.1, 3.0), Vec2(1.9, 3.0)))
        val rib = Solids.extrude(profile, Frame.WORLD.copy(origin = Vec3.Z), height, "rib").orThrow()
        return Booleans.union(stock, rib).orThrow()
    }

    private fun area(u: Double): Double = radius * u - (u * sqrt(radius * radius - u * u) + radius * radius * asin(u / radius)) / 2

    private fun moment(u: Double): Double {
        val h = sqrt(radius * radius - u * u)
        return radius * u * u / 2 + h * h * h / 3
    }

    private fun picked(part: Body) = part.edges.single { it.midpoint.distanceTo(at) < tolerance.linear }

    private fun added(part: Body): Double {
        val before = checkedProperties(part).volume
        val made = assertNotNull(RootFillet(part, picked(part), radius, tolerance).made("root"))
        val round = made.faces.single { it.surface is Cylinder }
        assertNear(radius, (round.surface as Cylinder).radius)
        assertTrue(!round.forward)
        return checkedProperties(made).volume - before
    }

    @Test
    fun aRootInsideAPocketAndOneBesideARibHaveTheSameSection() {
        assertNear(2 * area(depth), added(rib()))
        assertNear(2 * area(depth), added(pocket()))
    }

    @Test
    fun theEndWallsCanMeetBeforeTheTangentRail() {
        val end = depth - 0.1
        val band = area(depth) - area(end)
        val predicted = 2 * (moment(depth) - moment(end) - end * band)
        assertNear(predicted, added(corner()))
    }

    @Test
    fun aPocketAsksOnlyAboutNearbyWalls() {
        sameWork(pocket())
        sameWork(bentWall())
        sameWork(converging())
        sameWork(folded())
    }

    private fun sameWork(part: Body) {
        val edge = picked(part)
        val floor = part.facesOn(edge).single { it.normalAt(at).z > 0.0 }
        val side = part.facesOn(edge).single { it !== floor }
        fun checks(count: Int): Int {
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 * it), "far$it").faces }
            val model = Body(part.faces + others)
            var seen = 0
            val change = RootPocket(model, edge, radius, tolerance) { box, margin ->
                model.facesMeeting(box, margin).also { seen += it.size }
            }
            val made = assertNotNull(change.made(floor, side, height, "round"))
            assertSame(others.last(), made.faceCalled(others.last().name))
            return seen
        }
        val count = checks(10)
        assertTrue(count > 0)
        assertEquals(count, checks(1000))
    }

    @Test
    fun aSurroundingRingLeavesThePocketClearButAnInsertBlocksIt() {
        val part = pocket()
        val edge = picked(part)
        val floor = part.facesOn(edge).single { it.normalAt(at).z > 0.0 }
        val side = part.facesOn(edge).single { it !== floor }
        val section = Profile.circle(radius, Vec2(6.0, 0.0))
        val frame = Frame(Vec3(3.0, 3.0, 1.0), Vec3.X, Vec3.Z)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val ring = Solids.revolve(section, frame, axis, 2 * PI, "ring").orThrow()
        val model = Body(part.faces + ring.faces)
        val made = assertNotNull(RootPocket(model, edge, radius, tolerance).made(floor, side, height, "round"))
        val torus = ring.faces.first()
        assertSame(torus, made.faceCalled(torus.name))
        val insert = box(0.01, 0.01, 0.01, at + Vec3(0.0, 0.02, 0.01), "insert")
        val blocked = Body(model.faces + insert.faces)
        assertNull(RootPocket(blocked, edge, radius, tolerance).made(floor, side, height, "round"))
    }

    private fun bentWall(): Body {
        val stock = box(6.0, 6.0, 1.0, Vec3.ZERO, "stock")
        val profile = Profile.polygon(
            listOf(
                Vec2(2.0, 1.0),
                Vec2(3.0, 1.0),
                Vec2(3.0, 3.0),
                Vec2(3.2, 3.1),
                Vec2(3.8, 3.55),
                Vec2(3.8, 4.0),
                Vec2(2.0, 4.0),
            ),
        )
        val step = Solids.extrude(profile, Frame.WORLD.copy(origin = Vec3.Z), height, "step").orThrow()
        return Booleans.union(stock, step).orThrow()
    }

    private fun firstMoment(u: Double) = u * area(u) - moment(u) + moment(0.0)

    @Test
    fun aTurnInTheSideBesideTheRootRemainsInTheRound() {
        val part = bentWall()
        val edge = picked(part)
        val floor = part.facesOn(edge).single { it.normalAt(at).z > 0.0 }
        val side = part.facesOn(edge).single { it !== floor }
        val made = assertNotNull(RootPocket(part, edge, radius, tolerance).made(floor, side, height, "round"))
        val predicted = 2 * area(depth) + 0.5 * firstMoment(depth) + 0.25 * firstMoment(depth - 0.2)
        assertNear(predicted, checkedProperties(made).volume - checkedProperties(part).volume)
        assertEquals(5, made.faces.single { it.surface is Cylinder }.edges.size)
    }

    private fun converging(): Body {
        val stock = box(6.0, 6.0, 1.0, Vec3.ZERO, "stock")
        val profile = Profile.polygon(
            listOf(
                Vec2(2.0, 1.95),
                Vec2(3.0, 1.95),
                Vec2(3.0, 2.05),
                Vec2(3.4, 1.85),
                Vec2(3.4, 3.0),
                Vec2(2.0, 3.0),
            ),
        )
        val step = Solids.extrude(profile, Frame.WORLD.copy(origin = Vec3.Z), height, "step").orThrow()
        return Booleans.union(stock, step).orThrow()
    }

    @Test
    fun aLengthenedWallCanCloseAgainstTheShortenedWallBeforeTheRail() {
        val part = converging()
        val edge = picked(part)
        val floor = part.facesOn(edge).single { it.normalAt(at).z > 0.0 }
        val side = part.facesOn(edge).single { it !== floor }
        val made = assertNotNull(RootPocket(part, edge, radius, tolerance).made(floor, side, height, "round"))
        val end = depth - 0.2
        val predicted = (moment(depth) - moment(end) - end * (area(depth) - area(end))) / 2
        assertNear(predicted, checkedProperties(made).volume - checkedProperties(part).volume)
        assertEquals(3, made.faces.single { it.surface is Cylinder }.edges.size)
    }

    private fun folded(): Body {
        val stock = box(6.0, 6.0, 1.0, Vec3.ZERO, "stock")
        val profile = Profile.polygon(
            listOf(
                Vec2(2.0, 1.5),
                Vec2(3.0, 1.5),
                Vec2(3.0, 2.5),
                Vec2(3.8, 2.5),
                Vec2(3.8, 2.0),
                Vec2(3.2, 2.0),
                Vec2(3.2, 1.8),
                Vec2(4.0, 1.8),
                Vec2(4.0, 3.0),
                Vec2(2.0, 3.0),
            ),
        )
        val step = Solids.extrude(profile, Frame.WORLD.copy(origin = Vec3.Z), height, "step").orThrow()
        return Booleans.union(stock, step).orThrow()
    }

    @Test
    fun aFoldAcrossTheRailLeavesBothPartsOfTheFloor() {
        val part = folded()
        val edge = picked(part)
        val floor = part.facesOn(edge).single { it.normalAt(at).z > 0.0 }
        val side = part.facesOn(edge).single { it !== floor }
        val made = assertNotNull(RootPocket(part, edge, radius, tolerance).made(floor, side, height, "round"))
        val predicted = area(depth) - 0.2 * area(depth - 0.2)
        assertNear(predicted, checkedProperties(made).volume - checkedProperties(part).volume)
        assertEquals(2, made.facesAnswering(floor.name).size)
        assertEquals(8, made.faces.single { it.surface is Cylinder }.edges.size)
    }

    @Test
    fun unrelatedVolumesAddNoFacePairs() {
        val part = rib()
        val edge = picked(part)
        fun checks(count: Int): Long {
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 * it), "far$it").faces }
            val model = Body(part.faces + others)
            val before = BooleanWork.pairs
            val made = assertNotNull(RootFillet(model, edge, radius, tolerance).made("round"))
            assertSame(others.last(), made.faceCalled(others.last().name))
            return BooleanWork.pairs - before
        }
        val count = checks(10)
        assertTrue(count > 0)
        assertEquals(count, checks(1000))
    }
}
