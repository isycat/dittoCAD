package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A plate over a wall, its lower edge rounded and the rounding carried on by a leaning cone to the wall, as a fuel tank's
 * is: the cone moved out meets neither flat face near its own edges, and is carried past them to where it leaves them.
 */
class OutgrownConeTest {
    @Test
    fun aConeThatCarriesARoundedEdgeOnGrowsPastTheFacesBesideIt() {
        val body = part()
        val picked = body.faces.single { it.surface is Cone }
        val grown = Shells.moveFace(body, picked.name, MOVE).orThrow()
        val volume = checkedProperties(grown).volume - checkedProperties(body).volume
        assertEquals(change(), volume, EXACT, "volume added")
        val cones = grown.faces.filter { it.surface is Cone }
        assertEquals(2, cones.size, "the piece past the plate's underside, and the one that ends the rounded edge")
        assertTrue(cones.any { it.name == picked.name }, "the moved face keeps its name")
        cones.forEach { face -> assertTrue(face.edges.all { abs(apart(it.midpoint, MOVE)) < EXACT }, "${face.name} lies on the offset") }
        assertEquals(1, grown.faces.count { it.surface is Cylinder }, "the rounded edge runs on in one face")
    }

    private fun part(): Body {
        val plate = Solids.box(Vec3(START + LENGTH, DEPTH, HEIGHT), "plate", Frame(Vec3(-START, -DEPTH, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val wall = Solids.box(Vec3(LENGTH - WALL, DEPTH, HEIGHT), "wall", Frame(Vec3(WALL, -DEPTH, -DROP), Vec3.X, Vec3.Y)).orThrow()
        // Along x, the frame's own x is y and its y is z.
        val along = Frame(Vec3(-START, 0.0, 0.0), Vec3.Y, Vec3.Z)
        val sharp = ProfileLoop.Path(
            Vec2(0.0, 0.0),
            listOf(
                Segment.LineTo(Vec2(0.0, RADIUS)),
                Segment.ArcTo(Vec2(-RADIUS, 0.0), Vec2(-RADIUS, RADIUS), false),
                Segment.LineTo(Vec2(0.0, 0.0)),
            ),
        )
        val rounding = Solids.extrude(Profile(sharp), along, START + WALL, "rounding").orThrow()
        val corner = Solids.extrude(
            Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(WALL, 0.0), Vec2(WALL, middle(WALL)), Vec2(0.0, middle(0.0)))),
            Frame.WORLD,
            RADIUS,
            "corner",
        ).orThrow()
        val turned = Solids.revolve(
            Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(TALL * SLOPE, TALL), Vec2(0.0, TALL))),
            Frame.fromZ(APEX, AXIS).let { Frame(it.origin, it.x, it.z) },
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            2.0 * PI,
            "cone",
        ).orThrow()
        val cut = Booleans.subtract(corner, turned).orThrow()
        val blank = Booleans.union(plate, wall).orThrow()
        return Booleans.subtract(Booleans.subtract(blank, rounding).orThrow(), cut).orThrow()
    }

    private fun middle(x: Double): Double = APEX.y + (x - APEX.x) * AXIS.y / AXIS.x

    /** How far [p] lies from the cone moved out by [out]. */
    private fun apart(p: Vec3, out: Double): Double {
        val sine = SLOPE / sqrt(1.0 + SLOPE * SLOPE)
        val from = p - (APEX - AXIS * (out / sine))
        val high = from dot AXIS
        return sqrt(maxOf(0.0, (from dot from) - high * high)) * sqrt(1.0 - sine * sine) - high * sine
    }

    /** The heights at ([x], [y]) within the cone moved out by [out]: the roots of its quadratic in z. */
    private fun heights(x: Double, y: Double, out: Double): ClosedFloatingPointRange<Double>? {
        val square = 1.0 / (1.0 + SLOPE * SLOPE)
        val apex = APEX - AXIS * (out / (SLOPE * sqrt(square)))
        val from = Vec3(x, y, 0.0) - apex
        val high = from dot AXIS
        val a = AXIS.z * AXIS.z - square
        val b = high * AXIS.z - square * from.z
        val c = high * high - square * (from dot from)
        val root = b * b - a * c
        if (root <= 0.0) return null
        val ends = listOf((-b - sqrt(root)) / a, (-b + sqrt(root)) / a).sorted()
        return (ends[0]..ends[1]).takeIf { high + (ends[0] + ends[1]) / 2 * AXIS.z > 0.0 }
    }

    /**
     * The volume the move adds, summed over x and y by the midpoint rule from the heights each surface has there: within
     * the moved cone all below the plate is filled, and above its underside the plate is as it is beside the rounding.
     */
    private fun change(): Double {
        val step = 1.0 / PER_UNIT
        val rows = (-DEPTH * PER_UNIT).toInt() until (2 * PER_UNIT)
        return (-START.toInt() * PER_UNIT until LENGTH.toInt() * PER_UNIT).sumOf { i ->
            val x = (i + 0.5) * step
            rows.sumOf { j -> changeAt(x, (j + 0.5) * step) }
        } * step * step
    }

    private fun changeAt(x: Double, y: Double): Double {
        val within = heights(x, y, MOVE) ?: return 0.0
        val below = (minOf(within.endInclusive, 0.0) - within.start).coerceAtLeast(0.0).takeIf { x < WALL || y > 0.0 } ?: 0.0
        if (y > 0.0) return below
        val round = if (y < -RADIUS) 0.0 else RADIUS - sqrt(RADIUS * RADIUS - (y + RADIUS) * (y + RADIUS))
        val was = when {
            x > WALL -> 0.0
            x > 0.0 && y > middle(x) -> maxOf(round, minOf(heights(x, y, 0.0)?.start ?: RADIUS, RADIUS))
            else -> round
        }
        fun held(from: Double) = (within.endInclusive - maxOf(from, within.start, 0.0)).coerceAtLeast(0.0)
        return below + held(round) - held(was)
    }

    private companion object {
        val APEX = Vec3(-4.02, -0.319, -0.025)
        val AXIS = Vec3(0.9556, -0.1652, 0.2439).normalized()
        const val SLOPE = 0.2465
        const val RADIUS = 1.0
        const val MOVE = 1.0
        const val START = 12.0
        const val WALL = 3.0
        const val LENGTH = 36.0
        const val DEPTH = 14.0
        const val HEIGHT = 14.0
        const val DROP = 4.0
        const val TALL = 12.0
        const val PER_UNIT = 200
        const val EXACT = 1e-3
    }
}
