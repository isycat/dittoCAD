package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.gradient
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.math.sign

/**
 * A round that fills the whole way between two flat faces, as the end of a slot between its walls: a cylinder between
 * walls that face each other squarely, a cone between walls that lean to each other. It has no radius of its own to
 * keep. With a wall moved it is the round between the two where they then lie, gone square to the line the walls
 * would meet in and no way along it: a slot widened keeps its ends round, and where they were along it.
 */
internal class FullRound(private val round: Face, sides: Pair<List<Face>, List<Face>>, private val tolerance: Tolerance) : RoundAnew {
    override val face: FaceName get() = round.name

    private val walls: List<Face> = listOf(sides.first.first(), sides.second.first())

    private val between: Set<FaceName> = (sides.first + sides.second).mapTo(LinkedHashSet()) { it.name }

    private val middle: Vec3 = round.edges.first().midpoint

    private val flats: List<Plane> = walls.map {
        it.surface as? Plane
            ?: notBuilt("a ${round.surface::class.simpleName} that fills the way between faces not both flat is not made anew yet")
    }

    private val axis: Vec3 = when (val surface = round.surface) {
        is Cone -> surface.frame.z
        is Cylinder -> surface.frame.z
        else -> notBuilt("a ${surface::class.simpleName} that fills the way between two flat faces is not made anew yet")
    }

    private fun notBuilt(what: String): Nothing = fail(FailureKind.UNSUPPORTED_GEOMETRY, what, listOf(middle), listOf(round.name) + between)

    override fun touches(face: Face): Boolean = face.name in between

    override fun made(placing: RoundAnew.Placing): RoundAnew.Made = Full(placing::surfaceOf)

    /** The way along the round at [p], a point of it: its axis for a cylinder, the line to its tip for a cone. */
    private fun along(p: Vec3): Vec3 = when (val surface = round.surface) {
        is Cone -> surface.derivatives(surface.parameters(p)).second.normalized()
        else -> axis
    }

    /** The round with its walls on what [surfaceOf] gives. */
    private inner class Full(surfaceOf: (Face) -> Surface) : RoundAnew.Made {
        /** How far each wall has gone along its own normal. */
        private val gone: List<Double> = walls.zip(flats) { wall, flat ->
            val now = surfaceOf(wall) as? Plane
            if (now == null || (now.frame.z cross flat.frame.z).length > tolerance.angular) {
                notBuilt("a round that fills the way between walls the move turns or bends is not made anew yet")
            }
            -now.signedDistance(flat.frame.origin) / (now.frame.z dot flat.frame.z)
        }

        private val settled: Pair<Vec3, Surface> = when (val was = round.surface) {
            is Cone -> leaning(was)
            is Cylinder -> squarely(was)
            else -> notBuilt("a ${was::class.simpleName} that fills the way between two flat faces is not made anew yet")
        }

        /** How far the round goes, whole. */
        private val shift: Vec3 get() = settled.first

        override val surface: Surface get() = settled.second

        override val distance: Double = -surface.signedDistance(middle) * if (round.forward) 1.0 else -1.0

        /**
         * A cone between walls that lean, gone to touch both again: as far as each went along its normal, and no way
         * along the line they meet in. Where the walls have closed on it, it has no width left where the round lay.
         */
        private fun leaning(was: Cone): Pair<Vec3, Surface> {
            val (a, b) = flats.map { it.frame.z }
            val turn = a dot b
            val spread = 1.0 - turn * turn
            if (spread <=
                tolerance.angular * tolerance.angular
            ) {
                notBuilt("a cone between walls that face each other squarely is not made anew yet")
            }
            val shift = a * ((gone[0] - turn * gone[1]) / spread) + b * ((gone[1] - turn * gone[0]) / spread)
            val now = was.transformed(Transform.translation(shift))
            if (now.radius + now.slope * ((middle - now.frame.origin) dot now.frame.z) <= tolerance.linear) notBuilt(NO_ROOM)
            return shift to now
        }

        /** A cylinder between walls that face each other squarely: its axis midway between them, its radius half their gap. */
        private fun squarely(was: Cylinder): Pair<Vec3, Surface> {
            val (a, b) = flats.map { it.frame.z }
            val sides = flats.map { sign(it.signedDistance(was.frame.origin)) }
            val facing = sides[0] - sides[1] * (a dot b)
            if (flats.any { abs(abs(it.signedDistance(was.frame.origin)) - was.radius) > tolerance.linear } || abs(facing) < 1.0) {
                notBuilt("a cylinder that does not fill the way between the two walls it runs into is not made anew yet")
            }
            val across = (sides[0] * gone[0] - sides[1] * gone[1]) / facing
            val radius = was.radius + sides[0] * (across - gone[0])
            if (radius <= tolerance.linear) notBuilt(NO_ROOM)
            return (a * across).let { it to Cylinder(was.frame.copy(origin = was.frame.origin + it), radius) }
        }

        /** [p], a point of the round as it was, on the round as it is: as high along its axis, and on it from there. */
        private fun placed(p: Vec3): Vec3 {
            val ran = along(p)
            val q = p + shift - ran * ((shift dot axis) / (ran dot axis))
            return q - surface.gradient(q) * surface.signedDistance(q)
        }

        override fun gone(p: Vec3): Vec3 = round.surface.let { was -> p - was.gradient(p) * was.signedDistance(p) }.let { placed(it) - it }

        override fun footNear(p: Vec3, on: Surface, beside: Curve?): Vec3 = placed(p).let { it - on.gradient(it) * on.signedDistance(it) }

        override val spine: Curve? get() = null

        /** A straight line of the round, where [edge] parted two pieces of it. */
        override fun section(edge: Edge, beside: Curve?): Curve = when (val curve = edge.curve) {
            is Line -> Line(placed(edge.midpoint), curve.direction)
            else -> notBuilt("a round between two walls that ends beside another along a ${curve::class.simpleName} is not built yet")
        }

        /** The straight line the round touches [on] along, running the way [edge] ran. */
        override fun touching(edge: Edge, beside: Face, on: Surface): Curve {
            val foot = footNear(edge.midpoint, on)
            val line = edge.curve as? Line
            if (line == null || !touches(beside) || abs(surface.signedDistance(foot)) > tolerance.linear) {
                notBuilt("a round between two walls made anew beside ${beside.name}, which it ran smoothly into, is not built yet")
            }
            return Line(foot, line.direction)
        }
    }

    private companion object {
        const val NO_ROOM = "the faces a round runs between leave no room for it where the move takes one of them"
    }
}
