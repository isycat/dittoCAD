package dittocad.kernel.construct

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.gradient
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.facesCalledAny
import kotlin.math.abs
import kotlin.math.sign

/**
 * How a ball where three fillets meet stands from the corner it rounds. Its centre stands a radius from each of the three
 * faces the fillets round, touching each where the way `a` from the centre to that face meets it; the faces' planes there
 * meet in the corner, at the radius times `w` from the centre, where `a · w = 1` for each. The ball's middle, the point
 * of it towards the corner, so stands the radius times `|w| - 1` from it: `sqrt(3) - 1` at a square corner. A fillet's
 * middle stands from its sharp edge in the same way ([Round.radiusMovedBy]); where the faces are curved, their planes
 * at the contacts are read, as a fillet's sweep is.
 */
internal object BallReach {
    /**
     * The three contacts locate the middle of [ball] on [sphere]. There is no corner where the fillets
     * of [chain] beside it do not round three faces that meet at one corner, a radius from its centre.
     */
    fun of(ball: Face, sphere: Sphere, chain: List<Round>, body: Body, tolerance: Tolerance): Corner? {
        val supports = facesRound(ball, sphere, chain, body) ?: return null
        val ways = supports.map { toward(it, sphere.frame.origin) }
        val (a, b, c) = touching(ways, sphere.radius, tolerance).takeIf { it.size == CORNER } ?: return null
        val volume = a dot (b cross c)
        if (abs(volume) <= FLAT) return null
        val w = ((b cross c) + (c cross a) + (a cross b)) / volume
        return Corner(supports, sphere, w, tolerance).takeIf { it.reach > FLAT }
    }

    class Corner(private val supports: List<Face>, private val sphere: Sphere, private val w: Vec3, private val fit: Tolerance) {
        val reach = w.length - 1.0

        fun radius(round: Round, distance: Double): Double? {
            val change = if (round.arc.convex) -distance else distance
            val straight = round.radius + change / reach
            val cylinder = supports.mapNotNull { it.surface as? Cylinder }.distinct().singleOrNull() ?: return straight
            val planes = supports.filter { it.surface is Plane }.map { toward(it, sphere.frame.origin) }
            val (a, b) = touching(planes, sphere.radius, fit).takeIf { it.size == 2 } ?: return straight
            val point = sphere.frame.origin + w.normalized() * (sphere.radius - change)
            return BallOnCylinder(sphere, a, b, cylinder, fit).radiusAt(point)
        }
    }

    private fun toward(face: Face, centre: Vec3): Vec3 {
        val distance = face.surface.signedDistance(centre)
        return (face.surface.gradient(centre) * -sign(distance)).normalized()
    }

    /**
     * The ways from the ball's centre to where it touches the faces its fillets round, one for each place: a fillet run
     * along a wall that holes have cut into several faces rounds each of them, all on one plane, touched at one point
     * (the nozzle's r4 floor round along wall y = 10). Null where they touch it at other than three places.
     */
    private fun touching(ways: List<Vec3>, radius: Double, tolerance: Tolerance): List<Vec3> =
        ways.fold(emptyList<Vec3>()) { kept, way -> if (kept.any { it.distanceTo(way) * radius <= tolerance.linear }) kept else kept + way }

    /** The faces the fillets of [chain] beside [ball] round, each a radius from its centre; null where any is not. */
    private fun facesRound(ball: Face, sphere: Sphere, chain: List<Round>, body: Body): List<Face>? {
        val beside = chain.filter { round ->
            round.face != ball.name && body.facesCalled(round.face).any { it.edges.any(ball.edges::contains) }
        }
        val names = beside.flatMap { it.sides.first + it.sides.second }.toSet()
        val faces = body.facesCalledAny(names)
        val off = { face: Face -> abs(abs(face.surface.signedDistance(sphere.frame.origin)) - sphere.radius) > sphere.radius * OFF }
        return faces.takeIf { it.size >= CORNER && it.none(off) }
    }

    /** Faces round a corner. */
    private const val CORNER = 3

    /** The share of its radius a face may stand off the ball's centre more or less than the radius and still be one it touches. */
    private const val OFF = 1e-2

    /** Under this, three ways to the faces lie in one plane: they meet at no corner. */
    private const val FLAT = 1e-9
}
