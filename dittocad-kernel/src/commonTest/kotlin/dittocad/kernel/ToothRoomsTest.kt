package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals

/** A bevel wheel about z, its cones' common point at the origin: radii against depths below it. */
class ToothRoomsTest {
    private val base = 11.0
    private val foot = Vec2(4.2, 9.0)
    private val toe = Vec2(5.8, 8.06)
    private val tip = Vec2(4.2, 5.86)
    private val head = Vec2(3.08, 6.6)
    private val half = 0.224
    private val lean = 0.5
    private val turn = 0.319
    private val teeth = 3

    @Test
    fun roomsInTeethThatCloseOverTheRootStandApart() = shells(wall = 0.5, rooms = teeth)

    @Test
    fun teethTooThinForTheirWallsStaySolid() = shells(wall = 0.7, rooms = 0)

    private fun shells(wall: Double, rooms: Int) {
        val stock = wheel()
        val mouth = stock.faces.single { it.surface is Plane && it.bounds.max.z <= -base + 1e-6 }
        val made = Shells.shell(stock, wall, setOf(mouth.name), "shell").orThrow()
        val expected = hub(wall) + teeth * room(wall)
        assertEquals(expected, checkedProperties(stock).volume - checkedProperties(made).volume, 1e-4 * expected)
        assertEquals(1 + rooms, made.shells.size)
        val kept = made.faces.toSet()
        assertEquals(listOf(mouth), stock.faces.filter { it !in kept })
    }

    private fun wheel(): Body {
        val bare = turned(listOf(foot, head), "hub")
        val blank = turned(listOf(foot, toe, tip, head), "blank")
        return (0 until teeth).fold(bare) { body, i ->
            val middle = i * TWO_PI / teeth
            val tooth = listOf(middle - turn, middle + turn).foldIndexed(blank) { side, stock, at ->
                Booleans.intersect(stock, flank(at, "flank$i.$side")).orThrow()
            }
            Booleans.union(body, tooth).orThrow()
        }
    }

    private fun turned(rim: List<Vec2>, name: String): Body {
        val section = listOf(Vec2(0.0, base), Vec2(foot.x, base)) + rim + Vec2(0.0, head.y)
        return revolved(section.map { Vec2(it.x, -it.y) }, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), name)
    }

    private fun flank(at: Double, name: String): Body {
        val axis = Vec3(sin(lean) * cos(at), sin(lean) * sin(at), -cos(lean))
        val across = Vec3(-sin(at), cos(at), 0.0)
        val reach = 2 * base
        return revolved(listOf(Vec2(0.0, 0.0), Vec2(reach * tan(half), reach), Vec2(0.0, reach)), Frame(Vec3.ZERO, across, axis), name)
    }

    private fun revolved(section: List<Vec2>, frame: Frame, name: String): Body =
        Solids.revolve(Profile.polygon(section), frame, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), TWO_PI, name).orThrow()

    /** The hollow of the wheel without teeth: a cylinder, then a frustum up to the wall under the head. */
    private fun hub(wall: Double): Double {
        val slope = foot.x / foot.y
        val radius = foot.x - wall
        val bend = (radius + wall * hypot(1.0, slope)) / slope
        val roof = head.y + wall
        val narrow = radius - slope * (bend - roof)
        return PI * radius * radius * (base - bend) + PI * (bend - roof) * (radius * radius + radius * narrow + narrow * narrow) / 3
    }

    /** One tooth's room: at each radius and depth, the angle left between its two sides moved in. */
    private fun room(wall: Double): Double {
        val steps = 2000
        val dr = (toe.x - head.x) / steps
        val dd = (foot.y - tip.y) / steps
        return (0 until steps).sumOf { i ->
            (0 until steps).sumOf { j -> Vec2(head.x + (i + 0.5) * dr, tip.y + (j + 0.5) * dd).let { 2 * angle(it, wall) * it.x } }
        } * dr * dd
    }

    private fun angle(p: Vec2, wall: Double): Double {
        val under = p.x < foot.x - wall || inside(p, wall, toe, foot)
        val beside = p.y > head.y + wall || inside(p, wall, head, tip)
        val hub = p.y > head.y + wall && p.x < foot.x - wall && inside(p, wall, head, foot)
        val clear = (p dot p) - wall * wall
        val room = under && beside && inside(p, wall, tip, toe)
        if (hub || !room) return 0.0
        // A point lies wall deep in a cone from the origin where its reach along the axis is this.
        val along = wall * sin(half) + cos(half) * sqrt(clear)
        return (acos(((along - p.y * cos(lean)) / (p.x * sin(lean))).coerceIn(-1.0, 1.0)) - turn).coerceAtLeast(0.0)
    }

    private fun inside(p: Vec2, wall: Double, a: Vec2, b: Vec2): Boolean = (b - a).let { (it cross (p - a)) >= wall * it.length }
}
