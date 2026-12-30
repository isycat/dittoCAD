package dittocad.kernel.blend

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot

/** The solids inside whole cylinders, cones, spheres and tori, which keep a blend's wedge to one side of such a face. */
internal object WholeRound {
    /** Whether [surface] closes round a solid, the one [solid] makes. */
    fun stands(surface: Surface): Boolean = surface is Cylinder || surface is Cone || surface is Sphere

    /** [tool] kept inside [surface] where [keepInside], else outside it; skips the Boolean where its box clears [surface]. */
    fun clip(tool: Body, surface: Surface, keepInside: Boolean, name: String, fit: Tolerance): Body {
        if (tool.isEmpty) return tool
        return when (enclosure(surface, tool.bounds, fit.linear)) {
            Enclosure.INSIDE -> if (keepInside) tool else Body(emptyList())
            Enclosure.OUTSIDE -> if (keepInside) Body(emptyList()) else tool
            Enclosure.UNCLEAR -> {
                val whole = solid(surface, tool, name, fit)
                (if (keepInside) Booleans.intersect(tool, whole, fit) else Booleans.subtract(tool, whole, fit)).orFail()
            }
        }
    }

    private enum class Enclosure { INSIDE, OUTSIDE, UNCLEAR }

    private fun enclosure(surface: Surface, box: Aabb, fit: Double): Enclosure {
        val half = box.size / 2.0
        return when (surface) {
            is Sphere -> sphereEnclosure(surface, box.center, half.length, fit)
            is Cylinder -> cylinderEnclosure(surface, box.center, half, fit)
            is Cone -> coneEnclosure(surface, box.center, half, fit)
            else -> Enclosure.UNCLEAR
        }
    }

    private fun sphereEnclosure(sphere: Sphere, center: Vec3, reach: Double, fit: Double): Enclosure {
        val distance = center.distanceTo(sphere.frame.origin)
        return when {
            distance + reach < sphere.radius - fit -> Enclosure.INSIDE
            distance - reach > sphere.radius + fit -> Enclosure.OUTSIDE
            else -> Enclosure.UNCLEAR
        }
    }

    private fun cylinderEnclosure(cylinder: Cylinder, center: Vec3, half: Vec3, fit: Double): Enclosure {
        val radial = cylinder.frame.offAxis(center)
        val reach = radialReach(cylinder.frame, half)
        return when {
            radial + reach < cylinder.radius - fit -> Enclosure.INSIDE
            radial - reach > cylinder.radius + fit -> Enclosure.OUTSIDE
            else -> Enclosure.UNCLEAR
        }
    }

    private fun coneEnclosure(cone: Cone, center: Vec3, half: Vec3, fit: Double): Enclosure {
        val axis = cone.frame.z
        val zMid = (center - cone.frame.origin) dot axis
        val zHalf = halfExtent(axis, half)
        val rA = cone.radius + cone.slope * (zMid - zHalf)
        val rB = cone.radius + cone.slope * (zMid + zHalf)
        val rLow = minOf(rA, rB)
        val rHigh = maxOf(rA, rB)
        val radial = cone.frame.offAxis(center)
        val reach = radialReach(cone.frame, half)
        return when {
            rLow > fit && radial + reach < rLow - fit -> Enclosure.INSIDE
            rHigh < -fit || radial - reach > rHigh + fit -> Enclosure.OUTSIDE
            else -> Enclosure.UNCLEAR
        }
    }

    private fun halfExtent(axis: Vec3, half: Vec3): Double = abs(axis.x) * half.x + abs(axis.y) * half.y + abs(axis.z) * half.z

    private fun radialReach(frame: Frame, half: Vec3): Double = hypot(halfExtent(frame.x, half), halfExtent(frame.y, half))

    /** The solid inside [surface], as far as [held] reaches. */
    fun solid(surface: Surface, held: Body, name: String, fit: Tolerance): Body {
        val from = { origin: Vec3 -> held.bounds.size.length + (held.bounds.center - origin).length }
        return when (surface) {
            is Cylinder -> from(surface.frame.origin).let { reach ->
                Solids.cylinder(
                    surface.radius,
                    2 * reach,
                    name,
                    Frame.fromZ(surface.frame.origin - surface.frame.z * reach, surface.frame.z),
                    fit,
                )
            }
            is Cone -> turned(coneOutline(surface, from(surface.frame.origin), fit), surface.frame, name, fit)
            is Sphere -> turned(ballOutline(surface.radius), surface.frame, name, fit)
            is Torus -> turned(Profile.circle(surface.minor, Vec2(surface.major, 0.0)), surface.frame, name, fit)
            else -> error("no solid stands inside ${surface::class.simpleName}")
        }.orFail()
    }

    /** The half section [outline], its y along [frame]'s z, turned round that axis. */
    fun turned(outline: Profile, frame: Frame, name: String, fit: Tolerance) =
        Solids.revolve(outline, Frame(frame.origin, frame.x, frame.z), UPRIGHT, 2 * PI, name, fit)

    private fun ballOutline(radius: Double) = Profile(
        ProfileLoop.Path(
            Vec2(0.0, -radius),
            listOf(Segment.ArcTo(Vec2(0.0, radius), Vec2(0.0, 0.0), counterclockwise = true), Segment.LineTo(Vec2(0.0, -radius))),
        ),
    )

    /** Half the cone's section from [reach] below its frame to [reach] above, short of its apex. */
    private fun coneOutline(cone: Cone, reach: Double, fit: Tolerance): Profile {
        val apex = -cone.radius / cone.slope
        val low = if (cone.slope > 0.0) maxOf(-reach, apex) else -reach
        val high = if (cone.slope < 0.0) minOf(reach, apex) else reach
        val rims = listOf(low, high).map { Vec2(cone.radius + cone.slope * it, it) }.filter { it.x > fit.linear }
        return Profile.polygon(listOf(Vec2(0.0, low)) + rims + Vec2(0.0, high))
    }

    private val UPRIGHT = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
}
