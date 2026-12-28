package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.hermiteThrough
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

internal class BevelGear(
    private val gear: GearTeeth,
    mate: Int,
    shaft: Double,
    private val width: Double,
    private val bore: Double,
    private val tolerance: Tolerance,
) {
    // The pitch cones share the line of contact. The two back cones cut every generator in the same ratio.
    private val pitch = atan2(gear.teeth * sin(shaft), mate + gear.teeth * cos(shaft))
    private val distance = gear.pitchRadius / sin(pitch)
    private val scale = (distance - width) / distance
    private val base = asin(sin(pitch) * cos(gear.pressureAngle))
    private val step = TWO_PI / gear.teeth
    private val root = pitch - atan2(Gears.DEDENDUM * gear.module, distance)
    private val tip = pitch + atan2(Gears.ADDENDUM * gear.module, distance)
    private val start = maxOf(root, base)
    private val thickness = (gear.pitch / 2 - gear.backlash) / (2 * gear.pitchRadius)
    private val half = thickness + involute(pitch)

    // Unroll the base cone on a unit sphere. The length paid out is the arc turned on its small circle.
    private fun involute(angle: Double): Double {
        if (angle <= base) return 0.0
        val roll = acos((cos(angle) / cos(base)).coerceIn(-1.0, 1.0))
        return roll / sin(base) - atan2(sin(roll), sin(base) * cos(roll))
    }

    private fun radius(angle: Double) = distance * sin(angle) / cos(angle - pitch)

    private fun level(angle: Double) = distance * cos(angle) / cos(angle - pitch)

    private fun point(angle: Double): Vec3 {
        val azimuth = half - involute(angle)
        return Vec3(radius(angle) * cos(azimuth), radius(angle) * sin(azimuth), level(angle))
    }

    private fun rate(angle: Double): Vec3 {
        val azimuth = half - involute(angle)
        val sine = sin(angle)
        val roll = sqrt(maxOf(0.0, sine * sine - sin(base) * sin(base))) / (sin(base) * sine)
        val change = distance / cos(angle - pitch) / cos(angle - pitch)
        val radial = change * cos(pitch)
        val across = radius(angle) * roll
        return Vec3(
            radial * cos(azimuth) + across * sin(azimuth),
            radial * sin(azimuth) - across * cos(azimuth),
            -change * sin(pitch),
        )
    }

    private fun validate() {
        if (!(width > tolerance.linear && width < distance - tolerance.linear)) {
            fail(FailureKind.INVALID_INPUT, "the bevel gear's width must lie between zero and the pitch cone distance")
        }
        val seated = distance.isFinite() && root > tolerance.angular && level(root) > tolerance.linear
        if (!seated || tip >= PI - base) {
            fail(FailureKind.INVALID_INPUT, "the tooth reaches the axis or runs off the base cone")
        }
        val hub = bore == 0.0 || (bore.isFinite() && bore > tolerance.linear)
        if (!hub) {
            fail(FailureKind.INVALID_INPUT, "the bevel gear needs a positive bore radius or zero for a solid hub")
        }
        if (bore + tolerance.linear >= radius(root) * scale) {
            fail(FailureKind.INVALID_INPUT, "the bore reaches the tooth roots at the small end")
        }
        if (half - involute(tip) <= tolerance.angular || half - involute(start) >= step / 2 - tolerance.angular) {
            fail(FailureKind.INVALID_INPUT, "the bevel teeth close up at the tips or overlap at the roots")
        }
    }

    private fun frame(z: Double) = Frame.WORLD.copy(origin = Vec3.Z * z)

    private fun segment(a: Vertex, b: Vertex): Edge {
        val by = b.position - a.position
        return Edge(Line(a.position, by.normalized()), 0.0, by.length, a, b)
    }

    private inner class Ray(at: Vec3) {
        val outer = Vertex(at)
        val inner = Vertex(at * scale)
        val side = segment(inner, outer)
    }

    private inner class Strip(val low: Coedge, val high: Coedge, val from: Ray, val to: Ray, val surface: Surface) {
        fun face(name: String): Face {
            val loop = Loop(listOf(low, Coedge(to.side, true), high.reversed(), Coedge(from.side, false)))
            return Face(surface, low.forward, listOf(loop), FaceName(name))
        }
    }

    private fun arc(a: Ray, b: Ray, angle: Double, from: Double, to: Double): Strip {
        val z = level(angle)
        val r = radius(angle)
        val low = Edge(Circle(frame(z * scale), r * scale), from, to, a.inner, b.inner)
        val high = Edge(Circle(frame(z), r), from, to, a.outer, b.outer)
        val surface = when {
            abs(z) <= tolerance.linear -> Plane(Frame.fromZ(Vec3.ZERO, -Vec3.Z))
            z > 0.0 -> Cone(frame(z), r, r / z)
            else -> Cone(Frame.fromZ(Vec3.Z * z, -Vec3.Z), r, -r / z)
        }
        return Strip(Coedge(low, true), Coedge(high, true), a, b, surface)
    }

    private fun straight(a: Ray, b: Ray): Strip {
        val low = segment(a.inner, b.inner)
        val high = segment(a.outer, b.outer)
        val normal = (b.outer.position cross a.outer.position).normalized()
        return Strip(Coedge(low, true), Coedge(high, true), a, b, Plane(Frame.fromZ(Vec3.ZERO, normal)))
    }

    private val flank by lazy {
        hermiteThrough(::point, ::rate, start, tip, minOf(tolerance.linear, Gears.FLANK_ACCURACY))
    }

    private inner class Side(private val centre: Double, private val left: Boolean) {
        private fun place(p: Vec3): Vec3 {
            val y = if (left) -p.y else p.y
            return Vec3(p.x * cos(centre) - y * sin(centre), p.x * sin(centre) + y * cos(centre), p.z)
        }

        val foot = Ray(place(point(root)))
        private val baseRay = if (start > root) Ray(place(point(start))) else foot
        val top = Ray(place(point(tip)))

        fun strips(): List<Strip> {
            val outer = flank.copy(points = flank.points.map(::place))
            val inner = outer.copy(points = outer.points.map { it * scale })
            val low = Coedge(Edge(inner, start, tip, baseRay.inner, top.inner), left)
            val high = Coedge(Edge(outer, start, tip, baseRay.outer, top.outer), left)
            val surface = Ruled(inner, outer, start..tip)
            val main = Strip(low, high, if (left) baseRay else top, if (left) top else baseRay, surface)
            return when {
                foot === baseRay -> listOf(main)
                left -> listOf(straight(foot, baseRay), main)
                else -> listOf(main, straight(baseRay, foot))
            }
        }
    }

    private fun back(by: Double) = Cone(frame(level(root) * by), radius(root) * by, -1 / tan(pitch))

    private inner class Tooth(val centre: Double) {
        val left = Side(centre, true)
        val right = Side(centre, false)
        val span = half - involute(start)
        val seat = arc(left.foot, right.foot, root, centre - span, centre + span)

        fun gap(next: Tooth) = arc(right.foot, next.left.foot, root, centre + span, centre + step - span)

        fun faces(name: String): List<Face> {
            val angle = half - involute(tip)
            val end = arc(left.top, right.top, tip, centre - angle, centre + angle)
            val strips = left.strips() + end + right.strips()
            val outer = Loop(strips.map { it.high } + seat.high.reversed())
            val inner = Loop(strips.map { it.low } + seat.low.reversed()).reversed()
            return strips.mapIndexed { i, part -> part.face("$name.side$i") } + listOf(
                Face(back(1.0), true, listOf(outer), FaceName("$name.outer")),
                Face(back(scale), false, listOf(inner), FaceName("$name.inner")),
            )
        }
    }

    private fun circle(z: Double): Edge {
        val curve = Circle(frame(z), bore)
        val v = Vertex(curve.point(0.0))
        return Edge(curve, 0.0, TWO_PI, v, v)
    }

    fun solid(name: String): Body {
        validate()
        val teeth = List(gear.teeth) { Tooth(it * step) }
        val gaps = teeth.mapIndexed { i, tooth -> tooth.gap(teeth[(i + 1) % teeth.size]) }
        val ring = teeth.zip(gaps).flatMap { (tooth, gap) -> listOf(tooth.seat, gap) }
        val z = level(root)
        val low = Loop(ring.map { it.low }).reversed()
        val high = Loop(ring.map { it.high })
        val inner = if (bore > tolerance.linear) circle(z * scale) else null
        val outer = if (bore > tolerance.linear) circle(z) else null
        val bottom = listOfNotNull(low, inner?.let { Loop(listOf(Coedge(it, true))) })
        val top = listOfNotNull(high, outer?.let { Loop(listOf(Coedge(it, false))) })
        val hub = listOf(
            Face(Plane(frame(z * scale)), false, bottom, FaceName("$name.small")),
            Face(Plane(frame(z)), true, top, FaceName("$name.large")),
        )
        val hole = if (inner == null || outer == null) {
            emptyList()
        } else {
            val rings = listOf(Loop(listOf(Coedge(inner, false))), Loop(listOf(Coedge(outer, true))))
            listOf(Face(Cylinder(Frame.WORLD, bore), false, rings, FaceName("$name.bore")))
        }
        return Body(hub + hole + teeth.flatMapIndexed { i, tooth -> tooth.faces("$name.tooth$i") + gaps[i].face("$name.root$i") })
    }
}
