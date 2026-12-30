package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal class NotchedWheel(private val count: Int, raised: Boolean = false) {
    private val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
    private val upright = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
    private val start = Vec2(3.0, 0.0)
    private val run = Vec2(6.0, 0.0)
    private val corner = Vec2(10.0, 2.0)
    private val top = Vec2(10.0, 6.0)
    private val cap = if (raised) {
        listOf(Vec2(5.0, 6.0), Vec2(5.0, 7.0), Vec2(3.0, 7.0))
    } else {
        listOf(Vec2(3.0, 6.0))
    }

    fun make(radius: Double): Body {
        val wheel = Solids.revolve(section(radius), upright, axis, TWO_PI, "wheel").orThrow()
        val cut = (0 until count).fold(wheel) { stock, i ->
            Booleans.subtract(stock, notch(i)).orThrow()
        }
        val outer = cut.faces.filter { (it.surface as? Cylinder)?.radius == corner.x }
        fun bearing(face: Face): Double = face.bounds.center.let { atan2(it.y, it.x) }
        val names = outer.sortedBy(::bearing).mapIndexed { i, face -> face to FaceName("wheel.wall$i") }.toMap()
        val rounds = cut.faces.filter { it.surface is Torus }.sortedBy(::bearing)
            .mapIndexed { i, face -> face to FaceName("wheel.round$i") }.toMap()
        return Body(
            cut.faces.map { face ->
                val name = names[face] ?: rounds[face] ?: if (face.surface is Cone) FaceName("wheel.foot") else face.name
                Face(face.surface, face.forward, face.loops, name)
            },
        )
    }

    private fun section(radius: Double): Profile {
        if (radius == 0.0) return Profile.polygon(listOf(start, run, corner, top) + cap)
        val root = sqrt(5.0)
        val centre = Vec2(corner.x - radius, corner.y + radius * (root - 1.0) / 2.0)
        val contact = centre + Vec2(1.0, -2.0) * (radius / root)
        val path = listOf(
            Segment.LineTo(run),
            Segment.LineTo(contact),
            Segment.ArcTo(Vec2(corner.x, centre.y), centre, true),
            Segment.LineTo(top),
        ) + (cap + start).map { Segment.LineTo(it) }
        return Profile(ProfileLoop.Path(start, path))
    }

    private fun notch(i: Int): Body {
        val angle = (i + 0.25) * TWO_PI / count
        val across = Vec3(cos(angle), sin(angle), 0.0)
        val frame = Frame(-Vec3.Z, across, Vec3.Z cross across)
        val wedge = Profile.polygon(listOf(Vec2(9.4, 0.0), Vec2(11.0, -1.0), Vec2(11.0, 1.0)))
        return Solids.extrude(wedge, frame, 8.0, "notch$i").orThrow()
    }
}
