package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.offset
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import kotlin.math.PI

/** A shell opened through the whole side of a stud: the wall behind its cap would hold to nothing, so the stud goes with it. */
internal class StudOpening(private val body: Body, private val wall: Double, private val tolerance: Tolerance) {
    private val fit = tolerance.over(body)

    /** [body] shelled with its stud gone where the wall behind the stud's cap would stand free; null where it would not. */
    fun opened(open: Set<FaceName>, name: String): Body? {
        val slot = open.singleOrNull()?.let { body.facesCalled(it).singleOrNull() }
        val stud = slot?.let(::stud)?.takeIf { it.clears() } ?: return null
        return outcomeOf { stud.taken(name) }.orNull()
    }

    private fun stud(side: Face): Stud? {
        val frame = when (val surface = side.surface) {
            is Cylinder -> surface.frame
            is Cone -> surface.frame
            else -> null
        }
        val ends = side.loops.mapNotNull { loop -> loop.across(side)?.let { it to loop } }
        if (frame == null || !side.forward || ends.size != 2) return null
        val cap = ends.map { it.first }.singleOrNull { it.loops.size == 1 && it.square(frame) }
        val (base, foot) = ends.singleOrNull { it.first !== cap } ?: return null
        val mouth = base.loops.singleOrNull { loop -> loop.edges().toSet() == foot.edges().toSet() }
        return if (cap == null || mouth == null) null else Stud(side, frame, cap, base, mouth)
    }

    private fun Loop.edges() = coedges.map { it.edge }

    private fun Loop.across(side: Face): Face? = edges().flatMap(body::facesOn).filter { it !== side }.distinct().singleOrNull()

    private fun Face.square(axis: Frame) = (surface as? Plane)?.let { (it.frame.z cross axis.z).length <= fit.angular } == true

    private inner class Stud(val side: Face, val frame: Frame, val cap: Face, val base: Face, val mouth: Loop) {
        private val top = (cap.surface as Plane).frame.origin.let { frame.origin + frame.z * ((it - frame.origin) dot frame.z) }
        private val down = -cap.normalAt(top)

        /** Whether the wall behind the cap ends above the whole foot, touching no other wall. */
        fun clears(): Boolean {
            val under = cap.surface.offset(if (cap.forward) -wall else wall)
            return mouth.coedges.all { use ->
                val met = curveSurfaceContact(use.edge.curve, use.edge.start, use.edge.end, under, fit)
                level(use.startVertex.position) > wall && met.parameters.isEmpty() && !met.liesOnSurface
            }
        }

        fun taken(name: String): Body? {
            val floor = Face(base.surface, base.forward, base.loops - mouth, base.name, base.origins)
            val bare = carriedBody(body, mapOf(side to emptyList(), cap to emptyList(), base to listOf(floor)), emptyList())
            if (!BodyCheck.soundSince(bare, listOf(body), fit)) return null
            val closed = Shells.shell(bare, wall, emptySet(), name, tolerance).orNull()?.takeIf { it !== bare } ?: return null
            val foot = mouth.coedges.maxOf { maxOf(level(it.startVertex.position), level(it.edge.midpoint)) }
            return through(closed, "$name.${side.name.value}.opening", foot, body.bounds.size.length)
        }

        private fun level(point: Vec3) = (point - top) dot down

        private fun radius(level: Double) = when (val surface = side.surface) {
            is Cone -> surface.radius + surface.slope * ((top + down * level - surface.frame.origin) dot surface.frame.z)
            else -> (surface as Cylinder).radius
        }

        private fun tool(depth: Double, name: String): Body? {
            val section = listOf(Vec2(0.0, 0.0), Vec2(radius(0.0), 0.0), Vec2(radius(depth), depth), Vec2(0.0, depth))
            val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
            if (radius(depth) <= fit.linear) return null
            return Solids.revolve(Profile.polygon(section), Frame(top, frame.x, down), axis, 2 * PI, name, fit).orNull()
        }

        /** [closed] cut by the stud's side run on to where it ends in the hollow, between a depth too [short] and one [past] it. */
        private tailrec fun through(closed: Body, name: String, short: Double, past: Double): Body? {
            if (past - short <= fit.linear) return null
            val depth = minOf(short * 2, (short + past) / 2)
            val tool = tool(depth, name)
            val made = tool?.let { Booleans.subtract(closed, it, fit).orNull() }
            val left = tool?.faces.orEmpty().flatMap { made?.facesAnswering(it.name).orEmpty() }
            val (floors, sides) = left.partition { it.surface is Plane }
            return when {
                made == null || sides.size > 1 -> through(closed, name, short, depth)
                floors.isNotEmpty() -> through(closed, name, depth, past)
                else -> made.takeIf { sides.size == 1 && BodyCheck.soundSince(it, listOf(body), fit) }
            }
        }
    }
}
