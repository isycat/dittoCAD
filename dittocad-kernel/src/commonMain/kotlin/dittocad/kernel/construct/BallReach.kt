package dittocad.kernel.construct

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
     * The middle of [ball], laid on [sphere], stands this from the corner for each unit of radius; null where the fillets
     * of [chain] beside it do not round three faces that meet at one corner, a radius from its centre.
     */
    fun of(ball: Face, sphere: Sphere, chain: List<Round>, body: Body, tolerance: Tolerance): Double? {
        val centre = sphere.frame.origin
        val (a, b, c) = facesRound(ball, sphere, chain, body)?.map { face ->
            val distance = face.surface.signedDistance(centre)
            (face.surface.gradient(centre) * -sign(distance)).normalized()
        }?.let { ways -> touching(ways, sphere.radius, tolerance) } ?: return null
        val volume = a dot (b cross c)
        val w = ((b cross c) + (c cross a) + (a cross b)) / volume
        return (w.length - 1.0).takeIf { abs(volume) > FLAT && it > FLAT }
    }

    /**
     * The ways from the ball's centre to where it touches the faces its fillets round, one for each place: a fillet run
     * along a wall that holes have cut into several faces rounds each of them, all on one plane, touched at one point
     * (the nozzle's r4 floor round along wall y = 10). Null where they touch it at other than three places.
     */
    private fun touching(ways: List<Vec3>, radius: Double, tolerance: Tolerance): List<Vec3>? =
        ways.fold(emptyList<Vec3>()) { kept, way -> if (kept.any { it.distanceTo(way) * radius <= tolerance.linear }) kept else kept + way }
            .takeIf { it.size == CORNER }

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
