package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.ChamferChains
import dittocad.kernel.construct.Chamfers
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.WedgeWork
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TwoDistanceChainTest {
    private val bottom = FaceName("box.bottom")
    private val side = FaceName("box.side0")
    private val radius = 4.0
    private val block = box(30.0, 20.0, 10.0)
    private val rounded = Blends.fillet(block, Blends.edgesBetween(block, side, FaceName("box.side1")), radius, "round").orThrow()

    private fun cut(across: Double, down: Double) = Blends.chamfer(
        rounded,
        Blends.edgesBetween(rounded, bottom, side),
        across,
        "cut",
        chain = true,
        second = down,
        along = setOf(bottom),
    ).orThrow()

    private fun volume(across: Double, down: Double): Double {
        val straight = 30 + 20 - 2 * radius
        val turn = PI / 2 * (radius - across / 3)
        return rounded.properties.volume - across * down / 2 * (straight + turn)
    }

    @Test
    fun eitherSetbackCanLieOnTheCommonFace() {
        for ((across, down) in listOf(1.0 to 2.0, 2.0 to 1.0)) {
            val body = cut(across, down)
            val pieces = Chamfers.of(body).single()
            assertEquals(3, pieces.size)
            for (piece in pieces) {
                val face = piece.faces.single()
                val chain = checkNotNull(Chamfers.at(body, face))
                assertEquals(3, chain.size)
                for (stretch in chain) {
                    assertEquals(setOf(bottom), stretch.first)
                    assertEquals(across, stretch.distances.first, Tolerance.DEFAULT.linear)
                    assertEquals(down, stretch.distances.second, Tolerance.DEFAULT.linear)
                }
                assertScales(body, face, across, down)
            }
        }
    }

    private fun assertScales(body: Body, face: FaceName, across: Double, down: Double) {
        val closes = across * down / hypot(across, down)
        for (scale in listOf(0.0, 0.75, 1.25)) {
            val moved = Shells.moveFace(body, face, (1 - scale) * closes).orThrow()
            val expected = volume(across * scale, down * scale)
            assertNear(expected, checkedProperties(moved).volume, relative = 1e-9, what = "$face at $scale")
            val original = if (scale == 0.0) rounded else body
            assertEquals(original.faces.map { it.name }.toSet(), moved.faces.map { it.name }.toSet())
        }
    }

    @Test
    fun theConeAndItsFlatsSkipDistantFaces() {
        val body = cut(2.0, 1.0)
        val corner = body.faces.single { it.surface is Cone }
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3(100.0, 100.0, 2.0 * it + 1000.0), "box$it").faces }
            val work = WedgeWork()
            val found = ChamferChains.stretchesOf(Body(body.faces + others), corner.name, Tolerance.DEFAULT, work = work)
            assertEquals(3, found?.size)
            work.faces
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
