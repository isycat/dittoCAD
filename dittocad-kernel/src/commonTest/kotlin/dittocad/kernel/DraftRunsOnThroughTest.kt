package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.FaceRefit
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.coneSolid
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.carriedBody
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Round faces drafted about a side they lean well away from, so the drafted face runs past the faces it ended at. */
class DraftRunsOnThroughTest {
    /**
     * The round floor of a groove along a shaft, drafted about one of the groove's sides, lies clear over the other side:
     * it buries that one, and ends where that one did, at the round of the shaft and the chamfers of its ends.
     */
    @Test
    fun aFloorDraftedOverTheSideOfItsGrooveEndsAtTheShaft() {
        val plain = cylinder(SHAFT, LONG, "shaft")
        val shaft = Blends.chamfer(plain, plain.edges.filter { it.curve is Circle }, CHAMFER, "chamfer").orThrow()
        val open = box(SHAFT, SHAFT, LONG + 2, Vec3(SIDE, SIDE, -1.0), "groove")
        val body = Booleans.subtract(shaft, Booleans.subtract(open, cylinder(FLOOR, LONG + 4, "core", -2.0)).orThrow()).orThrow()
        val floor = body.faces.single { (it.surface as? Cylinder)?.radius == FLOOR }
        val drafted = Shells.draft(body, setOf(floor.name), ANGLE, Frame(Vec3(SIDE, 0.0, 0.0), Vec3.Y, Vec3.Z)).orThrow()

        val hinge = sqrt(FLOOR * FLOOR - SIDE * SIDE)
        val far = SIDE + SHAFT
        val above = listOf(Vec2(SIDE, hinge), Vec2(far, hinge - SHAFT * tan(ANGLE)), Vec2(far, far), Vec2(SIDE, far))
        val left = Solids.extrude(Profile.polygon(above), Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y), LONG + 2, "left").orThrow()
        val wanted = Booleans.subtract(shaft, left).orThrow()
        assertNear(checkedProperties(wanted).volume, checkedProperties(drafted).volume, 1e-9, "the groove filled up to the drafted floor:")
        assertEquals(wanted.faces.size, drafted.faces.size, "the floor, the side it turns about and the shaft's own faces")
    }

    /**
     * The floor of a groove along a shaft, a fillet that runs smoothly into both sides, drafted about one side: it buries
     * the other, and ends at the shaft's round with no wall standing over where that side began.
     */
    @Test
    fun aFilletFloorDraftedAboutOneSideOfItsGrooveEndsAtTheShaft() {
        val shaft = cylinder(SHAFT, LONG, "shaft")
        val grooved = Booleans.subtract(shaft, box(SHAFT, SHAFT, LONG + 2, Vec3(SIDE, SIDE, -1.0), "groove")).orThrow()
        val root = grooved.edges.filter { it.midpoint.distanceTo(Vec3(SIDE, SIDE, LONG / 2)) < 1e-6 }
        val body = Blends.fillet(grooved, root, ROOT, "root").orThrow()
        val floor = body.faces.single { (it.surface as? Cylinder)?.radius == ROOT }
        val drafted = Shells.draft(body, setOf(floor.name), ANGLE, Frame(Vec3(SIDE, 0.0, 0.0), Vec3.Y, Vec3.Z)).orThrow()

        val hinge = SIDE + ROOT
        val far = SIDE + SHAFT
        val above = listOf(Vec2(SIDE, hinge), Vec2(far, hinge - SHAFT * tan(ANGLE)), Vec2(far, far), Vec2(SIDE, far))
        val left = Solids.extrude(Profile.polygon(above), Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y), LONG + 2, "left").orThrow()
        val wanted = Booleans.subtract(shaft, left).orThrow()
        assertNear(checkedProperties(wanted).volume, checkedProperties(drafted).volume, 1e-9, "the groove filled up to the drafted floor:")
        assertEquals(wanted.faces.size, drafted.faces.size, "the floor, the side it turns about and the shaft's own faces")
    }

    /**
     * The piece of cone that takes one corner off the top of a hexagon nut, drafted about a flat beside it: the slope is so
     * flat that it runs on over the corners past it, along the curve the cone met the flat in carried on.
     */
    @Test
    fun aNutsChamferDraftedAboutItsFlatRunsOnAlongItsOwnCurve() {
        val nut = hexagon()
        val chamfer = nut.faces.filter { it.surface is Cone }.maxBy { it.bounds.min.x }
        val drafted = Shells.draft(nut, setOf(chamfer.name), ANGLE, Frame(Vec3(FLAT, 0.0, 0.0), Vec3.Y, Vec3.Z)).orThrow()
        val wanted = checkedProperties(nut).volume - takenOffTheNut()
        assertNear(wanted, checkedProperties(drafted).volume, 1e-6, "all over the slope cut away:")
    }

    private fun hexagon(): Body {
        val corners = List(6) { Vec2(CORNER * sin(it * PI / 3), CORNER * cos(it * PI / 3)) }
        val whole = Solids.extrude(Profile.polygon(corners), Frame(Vec3(0.0, 0.0, -TALL), Vec3.X, Vec3.Y), TALL, "nut").orThrow()
        val within = checkNotNull(coneSolid(Cone(Frame.WORLD, RIM, -1 / FALL), whole.bounds, FLAT, "cone", Tolerance.DEFAULT))
        return Booleans.intersect(whole, within).orThrow()
    }

    @Test
    fun aCarriedSectionKeepsTheSameWallOverTheOtherCorners() {
        val nut = hexagon()
        val chamfer = nut.faces.filter { it.surface is Cone }.maxBy { it.bounds.min.x }
        val pick = setOf(chamfer.name)
        val neutral = Frame(Vec3(FLAT, 0.0, 0.0), Vec3.Y, Vec3.Z)
        fun whole(factor: Double) = Shells.draft(nut, pick, ANGLE * factor, neutral).orThrow()
        val first = whole(1.0)
        val second = whole(1.005)
        val third = whole(1.01)
        val farther = whole(1.02)
        fun touchesCone(body: Body) = body.facesBeside(body.facesAnswering(chamfer.name).single()).any { it.surface is Cone }
        assertTrue(touchesCone(third))
        assertFalse(touchesCone(farther))
        val name = first.facesAnswering(chamfer.name).single().name
        assertTrue(first.faceCalled(name)?.surface is BSplineSurface)
        fun work() = listOf(MoveWork.surfacesRead, MoveWork.edgesRead, TracingWork.cells, Booleans.runs)
        fun counted(count: Int): List<Long> {
            // The spare solids fit outside the hexagon under the moving wall, within the same box.
            val step = TALL / 2 / count
            val side = step / 2
            val other = (0 until count).flatMap { i ->
                val origin = Vec3(FLAT - step, CORNER - step, -TALL + i * step)
                box(side, side, side, origin, "other$i").faces
            }
            val from = Body(nut.faces + other)
            assertEquals(nut.bounds, from.bounds)
            fun withOthers(body: Body) = carriedBody(from, nut.faces.associateWith { emptyList() }, body.faces)
            val one = withOthers(first)
            val two = withOthers(second)
            val three = withOthers(third)
            val beyond = withOthers(farther)
            val start = work()
            val draft = assertNotNull(FaceRefit.draft(from, one, pick, ANGLE, neutral))
            assertTrue(draft.agrees(ANGLE * 1.005, two))
            assertFalse(draft.agrees(ANGLE * 1.005, three))
            val preview = assertNotNull(draft.at(ANGLE * 1.01))
            assertFalse(draft.agrees(ANGLE * 1.02, beyond))
            assertNull(draft.at(ANGLE * 1.02))
            val delta = work().zip(start, Long::minus)
            assertTrue(delta.first() > 0L)
            assertEquals(0L, delta.last())
            assertSame(other.last(), preview.faceCalled(other.last().name))
            assertEquals(third.faceCalled(name)?.surface, preview.faceCalled(name)?.surface)
            val local = Body(preview.faces - other.toSet())
            assertEquals(third.faces.map { it.name to it.origins }, local.faces.map { it.name to it.origins })
            assertEquals(third.properties.volume, local.properties.volume, Tolerance.DEFAULT.linear)
            return delta
        }
        assertEquals(counted(10), counted(1_000))
    }

    /** What of the nut lies over the slope on the corner's side of the flat's middle, section by section away from the flat. */
    private fun takenOffTheNut(): Double {
        val step = 2 * FLAT / STEPS
        return (0 until STEPS).sumOf { sliceOver((it + 0.5) * step) * step }
    }

    /**
     * How much of the nut's section at [depth] from the flat lies over the curve the cone meets the flat in, moved out
     * along its normals by the depth's rise.
     */
    private fun sliceOver(depth: Double): Double {
        val rise = depth * tan(ANGLE)
        val x = FLAT - depth
        val half = CORNER - abs(x) / sqrt(3.0)
        val curve = (0..STEPS).map { i ->
            val y = 2 * CORNER * i / STEPS
            val fall = FALL * y / hypot(FLAT, y)
            Vec2(y + fall / hypot(1.0, fall) * rise, coneAt(FLAT, y) + rise / hypot(1.0, fall))
        }
        return curve.zipWithNext().sumOf { (a, b) ->
            val to = minOf(b.x, half)
            val middle = (a.x + to) / 2
            val slope = a.y + (b.y - a.y) * (middle - a.x) / (b.x - a.x)
            maxOf(minOf(0.0, coneAt(x, middle)) - slope, 0.0) * maxOf(to - a.x, 0.0)
        }
    }

    /** The height of the cone over a point: level with the nut's top a little past its flats. */
    private fun coneAt(x: Double, y: Double): Double = (RIM - hypot(x, y)) * FALL

    private fun cylinder(radius: Double, tall: Double, name: String, from: Double = 0.0) =
        Solids.extrude(Profile.circle(radius), Frame(Vec3(0.0, 0.0, from), Vec3.X, Vec3.Y), tall, name).orThrow()

    private companion object {
        const val SHAFT = 10.0
        const val FLOOR = 9.0
        const val ROOT = 1.3
        const val CHAMFER = 0.5
        const val SIDE = 6.3
        const val LONG = 5.0
        const val FLAT = 3.0
        const val RIM = 3.05
        const val CORNER = 3.4641016151377544
        const val FALL = 0.36397023426620234
        const val TALL = 2.0
        const val STEPS = 800
        const val ANGLE = PI / 60
    }
}
