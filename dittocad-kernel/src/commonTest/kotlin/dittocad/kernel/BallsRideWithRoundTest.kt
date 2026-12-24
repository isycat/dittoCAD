package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.FaceMoves
import dittocad.kernel.construct.Resurfacing
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A round rib sunk in a block's underside, its fillets meeting a wall's in balls: moved, all are rolled anew together. */
class BallsRideWithRoundTest {
    /** The block over z = 0 with the wall under it up to x = 0, and a rib of [radius] about a line [SUNK] over z = 0, [LONG] long. */
    private fun part(radius: Double): Body {
        val slab = Solids.box(Vec3(DEEP + LONG, 2 * HALF, HIGH), "slab", Frame.WORLD.copy(origin = Vec3(-DEEP, -HALF, 0.0))).orThrow()
        val wall = Solids.box(Vec3(DEEP, 2 * HALF, LOW), "wall", Frame.WORLD.copy(origin = Vec3(-DEEP, -HALF, -LOW))).orThrow()
        val rib = Solids.cylinder(radius, LONG + DEEP / 2, "rib", Frame.fromZ(Vec3(-DEEP / 2, 0.0, SUNK), Vec3.X)).orThrow()
        val sharp = Booleans.union(Booleans.union(slab, wall).orThrow(), rib).orThrow()
        return Blends.fillet(sharp, sharp.edges.filter { sharp.insideAt(it) }, ROUND, "round").orThrow()
    }

    /** Whether [edge] runs between two of the rib, the wall and the underside. */
    private fun Body.insideAt(edge: Edge): Boolean = facesOn(edge).let { faces -> faces.size == 2 && faces.all(::bounds) }

    private fun bounds(face: Face): Boolean = face.surface is Cylinder || face.edges.first().midpoint.let { at ->
        val normal = face.normalAt(at)
        (normal.distanceTo(Vec3.X) < 1e-9 && at.x < 1e-9) || (normal.distanceTo(Vec3.Z * -1.0) < 1e-9 && at.z > -1e-9)
    }

    private fun Body.rib(): Face = faces.single { face -> (face.surface as? Cylinder)?.let { abs(it.radius - RADIUS) < 1e-9 } == true }

    private fun Body.balls(): Int = faces.count { face -> (face.surface as? Sphere)?.let { abs(it.radius - ROUND) < 1e-9 } == true }

    /**
     * What the rib and its fillets fill under the block, less a constant, by the way of the fillets' ball: its middle keeps
     * ROUND off all three, so the air is the middle's room grown by the ball, by less towards the wall.
     */
    private fun under(radius: Double): Double {
        val (reach, sunk) = (radius + ROUND) to (SUNK + ROUND)
        val (turn, foot) = acos(sunk / reach) to sqrt(reach * reach - sunk * sunk)
        val segment = reach * reach * turn - sunk * foot
        val rim = 2 * turn * reach - 2 * foot
        return segment * LONG - rim * (ROUND * (LONG - ROUND) + PI * ROUND * ROUND / 4)
    }

    private fun assertRides(made: Body, body: Body, by: Double) {
        assertTrue(BodyCheck.findings(made).isEmpty(), "moved $by")
        assertEquals(body.faces.map { it.name }.toSet(), made.faces.map { it.name }.toSet(), "no step, moved $by")
        assertEquals(2, made.balls(), "balls, moved $by")
        assertEquals(under(RADIUS + by) - under(RADIUS), made.properties.volume - body.properties.volume, 1e-6, "moved $by")
    }

    /** The face moved with nothing taken off for it: its four fillets and two balls go with it, to where a wider rib's lie. */
    @Test
    fun theFilletsAndTheirBallsAreRolledAnewRoundTheMovedRib() {
        val body = part(RADIUS)
        for (by in listOf(0.5, -0.5)) {
            val sign = if (by < 0.0) -1.0 else 1.0
            val move = FaceMoves.moverOf(body, body.rib().name, sign, Tolerance.DEFAULT)(abs(by))
            assertRides(Resurfacing(body, move, Tolerance.DEFAULT).result(), body, by)
        }
    }

    private companion object {
        const val RADIUS = 5.0
        const val SUNK = 3.0
        const val ROUND = 0.5
        const val LONG = 12.0
        const val DEEP = 4.0
        const val HALF = 10.0
        const val HIGH = 9.0
        const val LOW = 6.0
    }
}
