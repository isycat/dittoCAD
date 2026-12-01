package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test

/**
 * A chassis plate whose narrow front tab kicks up a few degrees (owner, 2026-12-01, the RC buggy's chassis: its bottom
 * pushed out 11 mm was refused): pushed out, the bottom meets the kick-up's underside
 * far back along the plate, past where the plate narrows to the tab, so the tab's sides run back under the wide plate as
 * the walls of a notch whose roof is the kick-up's underside carried on.
 */
class KickedPlatePushedOutTest {
    /** The plate seen from the side, bottom at y = [BOTTOM], across its whole width, kicking up at the bend. */
    private fun side(): Body {
        val (s, c) = sin(ANGLE) to cos(ANGLE)
        val end = Vec2(BOTTOM + LENGTH * s, BEND + LENGTH * c)
        val over = Vec2(end.x + THICK * c, end.y - THICK * s)
        val inner = Vec2(TOP, over.y - (over.x - TOP) / s * c)
        val profile = listOf(Vec2(BOTTOM, BACK), Vec2(BOTTOM, BEND), end, over, inner, Vec2(TOP, BACK))
        return Solids.extrude(Profile.polygon(profile), Frame(Vec3(-HALF, 0.0, 0.0), Vec3.Y, Vec3.Z), 2 * HALF, "plate").orThrow()
    }

    /** What is cut off either side of the tab, from where the plate narrows on. */
    private fun beside(way: Double): Body {
        val past = HALF + 1.0
        val at = NARROWS - (past - HALF) * (TAB_START - NARROWS) / (HALF - TAB)
        val outline = listOf(Vec2(TAB, TAB_START), Vec2(past, at), Vec2(past, FRONT), Vec2(TAB, FRONT)).map { Vec2(it.x * way, it.y) }
        return Solids.extrude(
            Profile.polygon(
                if (way >
                    0
                ) {
                    outline
                } else {
                    outline.reversed()
                },
            ),
            Frame(Vec3(0.0, DEEP, 0.0), Vec3.X, Vec3.Z),
            2 * DEEP,
            "cut",
        ).orThrow()
    }

    private val plate = Booleans.subtract(Booleans.subtract(side(), beside(1.0)).orThrow(), beside(-1.0)).orThrow()

    /**
     * The volume [plate] gains with its bottom [by] further out: as deep as that beside the tab, and under the tab's width
     * only as deep as the kick-up's underside carried back lies under the bottom.
     */
    private fun gained(by: Double): Double {
        val flat = 2 * HALF * (NARROWS - BACK) + (HALF + TAB) * (TAB_START - NARROWS) + 2 * TAB * (BEND - TAB_START)
        val run = BEND - BACK
        val reach = by / tan(ANGLE)
        val underTab = if (reach <= run) by * reach / 2 + by * (run - reach) else tan(ANGLE) * run * run / 2
        return by * (flat - 2 * TAB * run) + 2 * TAB * underTab
    }

    @Test
    fun aKickedPlatesBottomPushedOutRunsTheTabsSidesBackUnderThePlate() {
        val volume = checkedProperties(plate).volume
        val bottom = plate.faces.single { face ->
            val plane = face.surface as? Plane
            plane != null && abs(plane.frame.origin.y - BOTTOM) < 1e-9 && abs(abs(plane.frame.z.y) - 1.0) < 1e-9
        }.name
        listOf(2.0, 11.0).forEach { by ->
            val moved = Shells.moveFace(plate, bottom, by).orThrow()
            assertNear(volume + gained(by), checkedProperties(moved).volume, 1e-6, "out $by:")
        }
    }

    /**
     * A shallow round recess in the bottom, under the tab, that the bottom's meeting with the kick-up's underside sweeps
     * past: it stays open, its wall run down to the bottom behind the meeting and to the kick-up's underside carried on
     * past it.
     */
    @Test
    fun aRecessTheNotchSweepsPastStaysOpen() {
        val under = Frame(Vec3(0.0, BOTTOM - 1.0, 0.0), Vec3.Z, Vec3.X)
        assertHoleStaysOpen(Solids.extrude(Profile.circle(HOLE, Vec2(HOLE_AT, -HOLE_X)), under, 1.0 + RECESS, "recess").orThrow())
    }

    /**
     * A countersunk screw hole through the plate (the buggy's chassis has them, a short wall at the bottom under the
     * countersink): its short wall runs down as the recess's does, the countersink and the hole above it as they were.
     */
    @Test
    fun aCountersunkHoleTheNotchSweepsPastStaysOpen() {
        val (low, sunk, top) = Triple(BOTTOM - 1.0, BOTTOM + RECESS, 0.0)
        val section = Profile.polygon(
            listOf(Vec2(0.0, low), Vec2(HOLE, low), Vec2(HOLE, sunk), Vec2(SCREW, sunk + HOLE - SCREW), Vec2(SCREW, top), Vec2(0.0, top)),
        )
        val at = Frame(Vec3(-HOLE_X, 0.0, HOLE_AT), Vec3.X, Vec3.Y)
        assertHoleStaysOpen(Solids.revolve(section, at, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "screw").orThrow())
    }

    /** [plate] with [hole] cut from it, its bottom pushed out 2 and 11 mm, the hole's wall at the bottom run on with it. */
    private fun assertHoleStaysOpen(hole: Body) {
        val holed = Booleans.subtract(plate, hole).orThrow()
        val volume = checkedProperties(holed).volume
        val bottom = holed.faces.single { face ->
            val plane = face.surface as? Plane
            plane != null && abs(plane.frame.origin.y - BOTTOM) < 1e-9 && abs(abs(plane.frame.z.y) - 1.0) < 1e-9
        }.name
        listOf(2.0, 11.0).forEach { by ->
            val moved = Shells.moveFace(holed, bottom, by).orThrow()
            val opened = PI * HOLE * HOLE * minOf(by, (BEND - HOLE_AT) * tan(ANGLE))
            assertNear(volume + gained(by) - opened, checkedProperties(moved).volume, 1e-6, "out $by:")
        }
    }

    private companion object {
        const val HALF = 74.0
        const val TAB = 21.0
        const val BACK = -200.0
        const val NARROWS = 98.0
        const val TAB_START = 118.0
        const val BEND = 120.0
        const val FRONT = 200.0
        const val TOP = -2.0
        const val BOTTOM = -5.0
        const val THICK = 3.0
        const val LENGTH = 25.0
        const val DEEP = 20.0
        const val ANGLE = 4.0 * PI / 180.0
        const val HOLE = 3.0
        const val HOLE_AT = 60.0
        const val HOLE_X = 10.0
        const val RECESS = 0.2
        const val SCREW = 1.5
    }
}
