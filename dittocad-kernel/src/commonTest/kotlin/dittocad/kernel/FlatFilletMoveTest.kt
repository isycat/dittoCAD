package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A fillet along a ridge that is nearly flat, its two faces turned only 10° from each other: its middle lies a fiftieth
 * of a millimetre from the sharp ridge, so pulled out that far or further it has no radius left, and the ridge is
 * sharp. Pushed in, it grows, and a push of half a millimetre is still made.
 */
class FlatFilletMoveTest {
    private val turn = 5.0 * PI / 180.0

    /** A block 40 wide whose top rises to a ridge along its middle, each half of the top 5° off level, the ridge rounded. */
    private fun ridge(): Body {
        val block = block()
        val top = block.edges.single { it.startVertex.position.x == 20.0 && it.endVertex.position.x == 20.0 }
        return Blends.fillet(block, listOf(top), RADIUS, "round").orThrow()
    }

    /** The block, its ridge sharp. */
    private fun block(): Body {
        val rise = 20.0 * tan(turn)
        val outline = listOf(Vec2(40.0, 0.0), Vec2(40.0, 10.0), Vec2(20.0, 10.0 + rise), Vec2(0.0, 10.0), Vec2(0.0, 0.0))
        val profile = Profile(ProfileLoop.Path(Vec2(0.0, 0.0), outline.map(Segment::LineTo)))
        return Solids.extrude(profile, Frame.WORLD, 10.0, "b").orThrow()
    }

    /** Pulled out to its ridge or past it, the fillet is gone and the ridge sharp: never refused (KB-30). */
    @Test
    fun aNearlyFlatFilletPulledPastItsRidgeLeavesTheRidgeSharp() {
        val body = ridge()
        val round = Rounds.of(body).single()
        val closes = RADIUS * (1.0 / cos(turn) - 1.0)
        assertNear(closes, round.closesAt, 1e-9, "its middle's way from the ridge")
        listOf(closes, 2.0 * closes, 10.0).forEach { by ->
            val sharp = Shells.moveFace(body, round.face, by).let { assertIs<Outcome.Done<Body>>(it, "pulled $by: $it").value }
            assertTrue(Rounds.of(sharp).isEmpty(), "pulled $by, no fillet is left")
            assertNear(
                checkedProperties(block()).volume,
                checkedProperties(sharp).volume,
                what = "pulled $by, the block with its ridge sharp",
            )
        }
        val near = Shells.moveFace(body, round.face, closes / 2.0).orThrow()
        assertNear(RADIUS / 2.0, Rounds.of(near).single().radius, 1e-6, "half the way, half the radius")
    }

    /**
     * A box's edge rounded 0.1 mm, as a bearing's in an RC buggy: square, the fillet's middle lies 0.0414 mm from the
     * sharp edge, and pulled out that far or further the box is sharp again. It was refused past 0.0414 mm.
     */
    @Test
    fun aSquareEdgesFilletPulledPastWhereItClosesLeavesTheEdgeSharp() {
        val box = Solids.box(Vec3(4.0, 3.0, 2.0), "box").orThrow()
        val edge = box.edges.first { it.startVertex.position.z != it.endVertex.position.z }
        val body = Blends.fillet(box, listOf(edge), SMALL, "round").orThrow()
        val round = Rounds.of(body).single()
        assertNear(SMALL * (sqrt(2.0) - 1.0), round.closesAt, 1e-9, "its middle's way from the edge")
        listOf(round.closesAt, 0.05, 1.0).forEach { by ->
            val sharp = Shells.moveFace(body, round.face, by).let { assertIs<Outcome.Done<Body>>(it, "pulled $by: $it").value }
            assertTrue(Rounds.of(sharp).isEmpty(), "pulled $by, no fillet is left")
            assertNear(checkedProperties(box).volume, checkedProperties(sharp).volume, what = "pulled $by, the box")
        }
    }

    @Test
    fun aNearlyFlatFilletPushedInGrows() {
        val body = ridge()
        val round = Rounds.of(body).single()
        val grown = Shells.moveFace(body, round.face, -0.5).orThrow()
        assertEquals(1, Rounds.of(grown).size, "still one fillet")
        assertNear(round.radiusMovedBy(-0.5), Rounds.of(grown).single().radius, 1e-6, "at the radius whose middle lies there")
    }

    /** A shallow concave cylinder meeting smooth end fillets steps radially past where its round closes instead of tearing them. */
    @Test
    fun aShallowConcaveBendWithSmoothEndsStepsRadially() {
        val rise = 20.0 * tan(turn)
        val outline = listOf(Vec2(40.0, 0.0), Vec2(40.0, 10.0), Vec2(20.0, 10.0 - rise), Vec2(0.0, 10.0), Vec2(0.0, 0.0))
        val profile = Profile(ProfileLoop.Path(Vec2(0.0, 0.0), outline.map(Segment::LineTo)))
        val valley = Solids.extrude(profile, Frame.WORLD, 10.0, "v").orThrow()
        val crease = valley.edges.single { it.startVertex.position.x == 20.0 && it.endVertex.position.x == 20.0 }
        val bent = Blends.fillet(valley, listOf(crease), 3.0, "bend").orThrow()
        val bendFace = bent.faces.single { it.surface is Cylinder }
        val endEdges = bendFace.edges.filter { it.curve is Circle }
        val body = Blends.fillet(bent, endEdges, 0.3, "end").orThrow()
        val moved = Shells.moveFace(body, bendFace.name, -0.5).let { assertIs<Outcome.Done<Body>>(it, "$it") }.value
        val drop = checkedProperties(body).volume - checkedProperties(moved).volume
        assertTrue(drop > 1.0, "steps radially into the solid instead of merely closing the shallow round: drop=$drop")
    }

    private companion object {
        const val RADIUS = 5.0

        /** A bearing's edge round. */
        const val SMALL = 0.1
    }
}
