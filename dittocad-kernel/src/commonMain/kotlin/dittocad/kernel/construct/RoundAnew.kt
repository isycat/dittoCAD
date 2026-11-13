package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.offset
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs

/**
 * A round beside a face moved that cannot be carried whole, the faces it runs between along its length no longer
 * lying as they did to each other: the fillet between a plate's top and a countersink, the round root between a
 * tooth's flanks, the round end of a slot between its walls. It is made anew between the two where they then lie.
 */
internal interface RoundAnew {
    val face: FaceName

    /** Whether the round runs smoothly into [face] along its length, along a line the move makes anew. */
    fun touches(face: Face): Boolean

    /** The round with each face it runs between lying where [placing] says. */
    fun made(placing: Placing): Made

    /** Where a move puts the faces a round runs between. */
    interface Placing {
        fun surfaceOf(face: Face): Surface

        /** How far the point of [face] nearest [p] goes: no way for a face that stays. */
        fun gone(face: Face, p: Vec3): Vec3
    }

    /** A round made anew. */
    interface Made {
        val surface: Surface

        /** How far the point of the round nearest [p] goes with it. */
        fun gone(p: Vec3): Vec3

        /** How far the round's middle goes along its outward normal, to first order. */
        val distance: Double

        /**
         * Where the round touches [on], a face it runs between, at the place along it that [p] lay at: where [beside],
         * the middle line of another round that [p] lies on too, touches its own.
         */
        fun footNear(p: Vec3, on: Surface, beside: Curve? = null): Vec3

        /** The line the round's middle runs along, where it has one of its own: none for a round that fills the way between two walls. */
        val spine: Curve?

        /**
         * [edge]'s curve, where the round ended beside another on its own line, of middle line [beside]: where the two
         * middle lines touch, or at the place along it that it lay at.
         */
        fun section(edge: Edge, beside: Curve?): Curve

        /** [edge]'s curve, along which the round touched [beside], where it touches it now that [beside] lies on [on]. */
        fun touching(edge: Edge, beside: Face, on: Surface): Curve
    }

    companion object {
        /**
         * [round] to be made anew between [sides], each the pieces of one face it runs into along its length: a round
         * that fills the whole way between two flat faces ([FullRound]), or one rolled at its radius ([RolledRound]).
         */
        fun of(round: Face, sides: Pair<List<Face>, List<Face>>, tolerance: Tolerance): RoundAnew {
            val flat = listOf(sides.first, sides.second).map { it.first().surface as? Plane }
            val facing = flat.filterNotNull().takeIf { it.size == 2 }?.let { (a, b) ->
                (a.frame.z cross b.frame.z).length <=
                    tolerance.angular
            }
            return if (round.surface is Cone || (round.surface is Cylinder && facing == true)) {
                FullRound(round, sides, tolerance)
            } else {
                RolledRound(round, sides, tolerance)
            }
        }
    }
}

/**
 * The point of [mine] where [other] touches it, running along it, nearest [near]: on a circle where a line runs along
 * it, the point of the circle whose way is the line's; on a line, the foot of the circle's point so found; and between
 * two circles in one plane, the point of the first on the line through both centres. None for two lines, which touch
 * all along or nowhere.
 */
private fun touchingAt(mine: Curve, other: Curve, near: Vec3): Vec3? = when {
    mine is Circle && other is Line -> alongCircle(mine, other.direction, near)
    mine is Line && other is Circle -> alongCircle(other, mine.direction, near)?.let { mine.point(mine.parameter(it)) }
    mine is Circle && other is Circle -> (other.frame.origin - mine.frame.origin).let { apart ->
        val across = apart - mine.frame.z * (apart dot mine.frame.z)
        if (across.length ==
            0.0
        ) {
            null
        } else {
            listOf(1.0, -1.0).map { mine.frame.origin + across.normalized() * (it * mine.radius) }.minBy { it.distanceTo(near) }
        }
    }
    else -> null
}

/** The point of [circle] nearest [near] whose way round it is [way]'s, or none where [way] runs out of its plane. */
private fun alongCircle(circle: Circle, way: Vec3, near: Vec3): Vec3? =
    (circle.frame.z cross way).takeIf { it.length > 0.0 }?.normalized()?.let { out ->
        listOf(1.0, -1.0).map { circle.frame.origin + out * (it * circle.radius) }.minBy { it.distanceTo(near) }
    }

/**
 * A round of one radius, as a ball rolled between the two faces it runs between leaves: made anew at that radius
 * between [sides] where they then lie. Its middle line is where the two meet once each is offset by the radius to the
 * round's side: a line gives a cylinder and a circle a torus about its axis, and the round touches each face along
 * that line's foot on it.
 */
internal class RolledRound(private val round: Face, private val sides: Pair<List<Face>, List<Face>>, private val tolerance: Tolerance) :
    RoundAnew {
    override val face: FaceName get() = round.name

    private val between: Set<FaceName> = (sides.first + sides.second).mapTo(HashSet()) { it.name }

    private val middle: Vec3 = round.edges.first().midpoint

    private val radius: Double = when (val surface = round.surface) {
        is Torus -> surface.minor
        is Cylinder -> surface.radius
        else -> notBuilt(
            "a ${surface::class.simpleName} that runs smoothly from the face moved into a face the move parts it from is not made anew yet",
        )
    }

    /** A point of the round's middle line, and how far it lies from each of the two faces, by their own normals. */
    private val centre: Vec3 = middle - round.surface.gradient(middle) * radius

    private val apart: Pair<Double, Double> =
        (sides.first.first().surface.signedDistance(centre) to sides.second.first().surface.signedDistance(centre)).also {
            if (abs(abs(it.first) - radius) > tolerance.linear || abs(abs(it.second) - radius) > tolerance.linear) {
                notBuilt("a round whose middle is not its radius from both faces it runs between is not made anew yet")
            }
        }

    private fun notBuilt(what: String): Nothing = fail(FailureKind.UNSUPPORTED_GEOMETRY, what, listOf(middle), listOf(round.name) + between)

    override fun touches(face: Face): Boolean = face.name in between

    override fun made(placing: RoundAnew.Placing): RoundAnew.Made = Rolled(placing)

    /**
     * The round made anew: its middle line, of the lines the offsets meet in the one beside where it lay. It goes along
     * that line as the face of its two that goes furthest takes it.
     */
    private inner class Rolled(private val placing: RoundAnew.Placing) : RoundAnew.Made {
        override val spine: Curve = (centre + gone(centre)).let { near ->
            val (first, second) = listOf(sides.first to apart.first, sides.second to apart.second).map { (side, far) ->
                placing.surfaceOf(side.first()).offset(far)
            }
            val met = intersect(first, second, tolerance) as? SurfaceIntersection.Curves
                ?: notBuilt("a round between two faces whose offsets meet in no line or circle is not made anew yet")
            met.curves.minByOrNull { it.point(it.parameter(near)).distanceTo(near) }
                ?: notBuilt("the faces a round runs between leave no room for it at its radius where the move takes one of them")
        }

        private val at: Vec3 = spine.point(spine.parameter(centre + gone(centre)))

        override val surface: Surface = round.surface.let { was ->
            when {
                was is Torus && spine is Circle && (spine.frame.z cross was.frame.z).length <= tolerance.angular ->
                    Torus(was.frame.copy(origin = spine.frame.origin), spine.radius, radius, was.seam)
                was is Cylinder && spine is Line && (spine.direction cross was.frame.z).length <= tolerance.angular ->
                    Cylinder(was.frame.copy(origin = at + was.frame.z * ((was.frame.origin - at) dot was.frame.z)), radius)
                else -> notBuilt(
                    "a round whose middle line becomes a ${spine::class.simpleName} of another kind or axis is not made anew yet",
                )
            }
        }

        override val distance: Double = -surface.signedDistance(middle) * if (round.forward) 1.0 else -1.0

        override fun gone(p: Vec3): Vec3 = listOf(sides.first, sides.second).map { placing.gone(it.first(), p) }.maxBy { it.length }

        override fun footNear(p: Vec3, on: Surface, beside: Curve?): Vec3 = (p + gone(p)).let { near ->
            val at = beside?.let { touchingAt(spine, it, near) } ?: spine.point(spine.parameter(near))
            at - on.gradient(at) * on.signedDistance(at)
        }

        /**
         * A circle round the round's middle line square to it, where [beside], the other's middle line, touches it: a round
         * along a wall that runs into a round end, both made anew, part where the line of the one touches the circle of
         * the other, and that slides along the wall many times as far as the wall goes where the slot tapers. Where the
         * two lines do not touch so, at the place along the line that [edge]'s lay at.
         */
        override fun section(edge: Edge, beside: Curve?): Curve = when (val curve = edge.curve) {
            is Circle -> curve.frame.origin.let { was ->
                val near = was + gone(was)
                squareAt(beside?.let { touchingAt(spine, it, near) } ?: spine.point(spine.parameter(near)), curve)
            }
            else -> notBuilt("a round made anew that ends beside another along a ${curve::class.simpleName} is not built yet")
        }

        /** [circle] moved to [at], a point of the middle line, square to the line there and turning the way it turned. */
        private fun squareAt(at: Vec3, circle: Circle): Circle {
            val along = spine.derivative(spine.parameter(at)).normalized().let { if ((it dot circle.frame.z) < 0.0) it * -1.0 else it }
            val x = (circle.frame.x - along * (circle.frame.x dot along)).normalized()
            return Circle(Frame(at, x, along cross x), circle.radius)
        }

        /** The foot of the round's middle line on [on], running the way [edge] ran. */
        override fun touching(edge: Edge, beside: Face, on: Surface): Curve {
            val foot = at - on.gradient(at) * on.signedDistance(at)
            if (!touches(beside) || abs(on.signedDistance(foot)) > tolerance.linear) {
                notBuilt("a round made anew beside ${beside.name}, which it ran smoothly into, is not built yet")
            }
            val ran = edge.curve.derivative((edge.start + edge.end) / 2)
            val turned = { curve: Curve -> (curve.derivative(curve.parameter(edge.midpoint)) dot ran) < 0.0 }
            return when (spine) {
                is Line -> Line(foot, spine.direction).let { if (turned(it)) Line(foot, spine.direction * -1.0) else it }
                is Circle -> {
                    val centred = spine.frame.origin + spine.frame.z * ((foot - spine.frame.origin) dot spine.frame.z)
                    val frame = spine.frame.copy(origin = centred)
                    Circle(frame, foot.distanceTo(centred)).let {
                        if (turned(it)) Circle(Frame(centred, frame.x, frame.y * -1.0), it.radius) else it
                    }
                }
                else -> notBuilt("a round made anew along a ${spine::class.simpleName} is not built yet")
            }
        }
    }
}
