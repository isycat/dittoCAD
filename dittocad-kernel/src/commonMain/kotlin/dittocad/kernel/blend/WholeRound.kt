package dittocad.kernel.blend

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
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI

/** The solids inside whole cylinders, cones, spheres and tori, which keep a blend's wedge to one side of such a face. */
internal object WholeRound {
    /** Whether [surface] closes round a solid, the one [solid] makes. */
    fun stands(surface: Surface): Boolean = surface is Cylinder || surface is Cone || surface is Sphere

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
