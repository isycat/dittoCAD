package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Reimprint
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Faces meeting anew round a move where curved faces are among them ([Reimprint]): a side moved through a hole, a hole
 * moved out through a side, a side moved through a boss. Each result is checked sound, alike however its pieces are
 * ordered, and against the same solid built by Booleans.
 */
class ReimprintCurvedTest {
    private fun moved(body: Body, faces: List<Face>, by: Vec3): Body {
        val surfaces = faces.associateWith { it.surface.transformed(Transform.translation(by)) }
        val made = Reimprint(body, surfaces, Tolerance.DEFAULT).result()
        assertNotNull(made, "made")
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).map { it.message }, "sound")
        for (order in 1..SHUFFLES) {
            val again = Reimprint(body, surfaces, Tolerance.DEFAULT, order).result()
            assertNotNull(again, "made in order $order")
            assertNear(made.properties.volume, again.properties.volume, 1e-12, "volume alike in order $order:")
            assertEquals(shape(made), shape(again), "faces alike in order $order")
        }
        return made
    }

    private fun shape(body: Body) = body.faces.map { face ->
        Triple(face.name.value, face.loops.size, face.loops.sumOf { it.coedges.size })
    }
        .sortedBy { it.first }

    private fun alike(expected: Body, made: Body, what: String) {
        assertNear(expected.properties.volume, made.properties.volume, 1e-9, "$what volume:")
        assertEquals(expected.faces.size, made.faces.size, "$what faces")
    }

    private fun hole(x: Double) = cylinder(RADIUS, HIGH + 2.0, Frame(Vec3(x, DEEP / 2, -1.0), Vec3.X, Vec3.Y), "hole")

    private fun drilled(): Body = Booleans.subtract(box(WIDE, DEEP, HIGH), hole(CENTRE)).orThrow()

    private fun side(body: Body): List<Face> = listOf(
        body.faces.single {
            it.surface is Plane && it.normalAt(it.edges.first().midpoint).x > 0.5 && it.bounds.min.x > WIDE - 1e-9 &&
                it.bounds.max.x < WIDE + 1e-9
        },
    )

    @Test
    fun aSideMovedInStopsShortOfAHole() {
        val body = drilled()
        val made = moved(body, side(body), Vec3(-0.5, 0.0, 0.0))
        alike(Booleans.subtract(box(WIDE - 0.5, DEEP, HIGH), hole(CENTRE)).orThrow(), made, "short of the hole")
    }

    @Test
    fun aSideMovedInPastAHoleOpensItIntoASlot() {
        val body = drilled()
        val made = moved(body, side(body), Vec3(-1.5, 0.0, 0.0))
        alike(Booleans.subtract(box(WIDE - 1.5, DEEP, HIGH), hole(CENTRE)).orThrow(), made, "through the hole")
    }

    @Test
    fun aHoleMovedOutThroughASideOpensIntoASlot() = listOf(0.5, 1.5).forEach { by ->
        val body = drilled()
        val wall = body.faces.filter { it.surface is Cylinder }
        val made = moved(body, wall, Vec3(by, 0.0, 0.0))
        alike(Booleans.subtract(box(WIDE, DEEP, HIGH), hole(CENTRE + by)).orThrow(), made, "hole moved $by")
    }

    private fun bossed(): Body {
        val boss = cylinder(RADIUS, 2.0, Frame(Vec3(WIDE, DEEP / 2, HIGH / 2), Vec3.Y, Vec3.Z), "boss")
        return Booleans.union(box(WIDE, DEEP, HIGH), boss).orThrow()
    }

    @Test
    fun aSideMovedOutAlongABossOnItShortensIt() {
        val body = bossed()
        val made = moved(body, side(body), Vec3(1.0, 0.0, 0.0))
        val boss = cylinder(RADIUS, 1.0, Frame(Vec3(WIDE + 1.0, DEEP / 2, HIGH / 2), Vec3.Y, Vec3.Z), "boss")
        alike(Booleans.union(box(WIDE + 1.0, DEEP, HIGH), boss).orThrow(), made, "along the boss")
    }

    @Test
    fun aSideMovedOutPastABossOnItBuriesIt() = listOf(2.0, 3.0).forEach { by ->
        val body = bossed()
        val made = moved(body, side(body), Vec3(by, 0.0, 0.0))
        alike(box(WIDE + by, DEEP, HIGH), made, "past the boss by $by")
    }

    private companion object {
        const val WIDE = 10.0
        const val DEEP = 6.0
        const val HIGH = 4.0
        const val RADIUS = 1.0
        const val CENTRE = 8.0
        const val SHUFFLES = 6
    }
}
