package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.UnequalInTurn
import dittocad.kernel.blend.stoppedSquare
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceReads
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Counted scale checks for [UnequalInTurn] and [stoppedSquare]:
 * - [UnequalInTurn] reads identical faces beside 10 vs 1,000 unrelated boxes (O(1) faceCalled and edgesEnding lookups
 *   instead of O(F) whole-body walks), producing exact volume parity.
 * - [stoppedSquare] checks only [facesSince] and vertex-incident edges, scaling independently of unrelated faces on the
 *   solid.
 */
class BlendEndsScaleWorkTest {
    private val fit = Tolerance.DEFAULT

    private fun withFarBoxes(base: Body, count: Int): Body {
        val far = (1..count).flatMap { i ->
            box(FAR_SIZE, FAR_SIZE, FAR_SIZE, Vec3(FAR_OFFSET + i * FAR_STEP, 0.0, 0.0), "far$i").faces
        }
        return Body(base.faces + far)
    }

    /** A single-shell L-block joined on its far x-face to a bar carrying [teeth] unrelated distant notches. */
    private fun steppedBlock(teeth: Int): Body {
        val lBase = Booleans.union(
            box(BOX_SIZE, BOX_SIZE, STEP_HEIGHT, name = "base"),
            box(STEP_WIDTH, BOX_SIZE, BOX_SIZE, name = "wall"),
            fit,
        ).orThrow()
        val startX = BOX_SIZE + TOOTH_OFFSET
        val endX = startX + teeth * TOOTH_PITCH
        val notches = (0 until teeth).flatMap { i ->
            val x0 = startX + (teeth - 1 - i) * TOOTH_PITCH
            listOf(Vec2(x0 + TOOTH_WIDTH, 1.0), Vec2(x0 + TOOTH_WIDTH, 1.0 + TOOTH_DEPTH), Vec2(x0, 1.0 + TOOTH_DEPTH), Vec2(x0, 1.0))
        }
        val barProfile = Profile.polygon(
            listOf(
                Vec2(BOX_SIZE, 1.0),
                Vec2(BOX_SIZE, STEP_HEIGHT - 1.0),
                Vec2(endX, STEP_HEIGHT - 1.0),
                Vec2(endX, 1.0),
            ) + notches,
        )
        val bar = Solids.extrude(barProfile, Frame(Vec3(0.0, BOX_SIZE - 2.0, 0.0), Vec3.X, Vec3.Z), BOX_SIZE - 4.0, "bar").orThrow()
        return Body(Booleans.union(lBase, bar, fit).orThrow().faces.toList())
    }

    private fun warm(body: Body) {
        body.bounds
        body.shelledHeld.value
        body.faceLevelsHeld.value
        body.edgeLevelsHeld.value
        body.facesOfHeld.value
        body.usesOfHeld.value
        body.facesAtHeld.value
        body.calledHeld.value
        body.answeringHeld.value
        body.ranksHeld.value
    }

    @Test
    fun unequalInTurnScalesIndependentlyOfUnrelatedBoxes() {
        val results = listOf(SMALL_COUNT, LARGE_COUNT).map { n ->
            val stock = withFarBoxes(box(BOX_SIZE, BOX_SIZE, BOX_SIZE, name = "b"), n)
            warm(stock)
            val corner = stock.vertices.first {
                it.position.distanceTo(Vec3(BOX_SIZE, BOX_SIZE, BOX_SIZE)) <= fit.linear
            }
            val three = stock.edgesEnding(corner)
            assertEquals(3, three.size)
            val radii: Map<Edge, Double> = mapOf(three[0] to BIG_RADIUS, three[1] to SMALL_RADIUS, three[2] to SMALL_RADIUS)
            val readsBefore = FaceReads.faces
            val made = assertNotNull(
                UnequalInTurn(stock, radii, fit) { on, edges, r ->
                    Blends.fillet(on, edges, r, "u", fit).orThrow()
                }.result(),
            )
            val reads = FaceReads.faces - readsBefore
            val taken = MassProperties.taken(stock, made, stock.bounds)
            reads to taken
        }
        val (smallReads, smallTaken) = results[0]
        val (largeReads, largeTaken) = results[1]
        assertEquals(smallReads, largeReads, "UnequalInTurn face reads grew with unrelated boxes: $smallReads vs $largeReads")
        assertEquals(smallTaken, largeTaken, 1e-6, "UnequalInTurn volume must match across 10 vs 1,000 unrelated boxes")
        assertTrue(smallTaken > 0.0)
    }

    @Test
    fun stoppedSquareScalesIndependentlyOfUnrelatedFaces() {
        val results = listOf(SMALL_TEETH, LARGE_TEETH).map { n ->
            val stock = steppedBlock(n)
            warm(stock)
            val inside = stock.edges.first {
                it.curve is Line &&
                    it.midpoint.x in (STEP_WIDTH - 0.1)..(STEP_WIDTH + 0.1) &&
                    it.midpoint.z in (STEP_HEIGHT - 0.1)..(STEP_HEIGHT + 0.1)
            }
            assertNotNull(stock.stoppedSquare(inside, SMALL_RADIUS, "sq", fit))
            val readsBefore = FaceReads.faces
            val made = assertNotNull(stock.stoppedSquare(inside, SMALL_RADIUS, "sq", fit))
            val reads = FaceReads.faces - readsBefore
            reads to MassProperties.taken(stock, made, stock.bounds)
        }
        val (smallReads, smallTaken) = results[0]
        val (largeReads, largeTaken) = results[1]
        assertEquals(smallTaken, largeTaken, 1e-6, "stoppedSquare volume must match across small and large face counts")
        assertEquals(smallReads, largeReads, "stoppedSquare face reads grew with unrelated faces: $smallReads vs $largeReads")
    }

    private companion object {
        const val BOX_SIZE = 20.0
        const val STEP_HEIGHT = 8.0
        const val STEP_WIDTH = 8.0
        const val BIG_RADIUS = 2.5
        const val SMALL_RADIUS = 1.0
        const val FAR_SIZE = 2.0
        const val FAR_OFFSET = 500.0
        const val FAR_STEP = 10.0
        const val TOOTH_OFFSET = 20.0
        const val TOOTH_PITCH = 2.0
        const val TOOTH_WIDTH = 1.0
        const val TOOTH_DEPTH = 1.0
        const val SMALL_COUNT = 10
        const val LARGE_COUNT = 1_000
        const val SMALL_TEETH = 10
        const val LARGE_TEETH = 250
    }
}
