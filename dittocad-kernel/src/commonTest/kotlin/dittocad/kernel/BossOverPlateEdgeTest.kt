package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A boss standing on a plate and overhanging its edge: its foot round on the plate is cut off by the plate's side where
 * the plate stops under it, and with the round under the overhang as well the two meet there on the boss's side. Both
 * were refused at that corner.
 */
class BossOverPlateEdgeTest {
    private fun bossAt(x: Double): Body {
        val boss = Solids.cylinder(RADIUS, 10.0, "b", Frame(Vec3(x, 20.0, PLATE), Vec3.X, Vec3.Y)).orThrow()
        return Booleans.union(box(40.0, 40.0, PLATE), boss).orThrow()
    }

    /** The boss's foot: on the plate, and with [under] the round edge under its overhang too. */
    private fun foot(body: Body, under: Boolean): List<Edge> = body.edges.filter { edge ->
        abs(edge.midpoint.z - PLATE) < 1e-9 && edge.curve !is Line &&
            (under || body.faces.any { edge in it.edges && it.bounds.min.x < 1.0 })
    }

    /** What a blend of [area] whose middle lies [off] from the boss's axis adds round half the boss. */
    private fun halfRing(area: Double, off: Double) = PI * off * area

    @Test
    fun theFootRoundOfABossOnThePlatesEdgeEndsOnThePlatesSide() {
        val body = bossAt(40.0)
        val fillet = Blends.fillet(body, foot(body, under = false), SIZE, "f").orThrow()
        val chamfer = Blends.chamfer(body, foot(body, under = false), SIZE, "c").orThrow()
        val before = checkedProperties(body).volume
        assertEquals(halfRing(ROUND, RADIUS + MIDDLE), checkedProperties(fillet).volume - before, 1e-9, "the fillet adds half a ring")
        assertEquals(halfRing(SIZE * SIZE / 2, RADIUS + SIZE / 3), checkedProperties(chamfer).volume - before, 1e-9, "the chamfer")
        // The plate's side runs up over the round's end.
        val side = fillet.faces.single { it.surface is Plane && abs(it.bounds.min.x - 40.0) < 1e-9 && abs(it.bounds.max.x - 40.0) < 1e-9 }
        assertEquals(PLATE + SIZE, side.bounds.max.z, 1e-9, "the side's top: ${side.bounds}")
    }

    @Test
    fun theFootAndUndersideRoundsMeetOnTheBossAboveThePlatesSide() {
        val body = bossAt(40.0)
        val fillet = Blends.fillet(body, foot(body, under = true), SIZE, "f").orThrow()
        val chamfer = Blends.chamfer(body, foot(body, under = true), SIZE, "c").orThrow()
        val before = checkedProperties(body).volume
        assertEquals(
            halfRing(ROUND, RADIUS + MIDDLE) - halfRing(ROUND, RADIUS - MIDDLE),
            checkedProperties(fillet).volume - before,
            1e-9,
            "the fillet adds on the plate what it takes under the overhang, a ring further out",
        )
        assertEquals(
            halfRing(SIZE * SIZE / 2, RADIUS + SIZE / 3) - halfRing(SIZE * SIZE / 2, RADIUS - SIZE / 3),
            checkedProperties(chamfer).volume - before,
            1e-9,
            "the chamfer",
        )
    }

    @Test
    fun aBossOverhangingByLessOrMoreThanHalfIsRoundedTheSameWay() {
        for (x in listOf(37.0, 43.0)) {
            val body = bossAt(x)
            val before = checkedProperties(body).volume
            val onPlate = foot(body, under = false)
            val under = foot(body, under = true) - onPlate.toSet()
            for (chamfer in listOf(false, true)) {
                val change = { edges: List<Edge> ->
                    val made = if (chamfer) Blends.chamfer(body, edges, SIZE, "c") else Blends.fillet(body, edges, SIZE, "f")
                    checkedProperties(made.orThrow()).volume - before
                }
                val (both, plateOnly, underOnly) = listOf(onPlate + under, onPlate, under).map(change)
                assertTrue(plateOnly > 0.0 && underOnly < 0.0, "at $x, chamfer $chamfer: $plateOnly on the plate, $underOnly under")
                assertEquals(plateOnly + underOnly, both, 1e-9, "at $x, chamfer $chamfer: the two rounds do not touch")
            }
        }
    }

    private companion object {
        const val PLATE = 5.0
        const val RADIUS = 6.0
        const val SIZE = 2.0

        /** A fillet's section, and how far its middle lies from the corner it fills along each face. */
        const val ROUND = (1 - PI / 4) * SIZE * SIZE
        const val MIDDLE = SIZE * (10 - 3 * PI) / (12 - 3 * PI)
    }
}
