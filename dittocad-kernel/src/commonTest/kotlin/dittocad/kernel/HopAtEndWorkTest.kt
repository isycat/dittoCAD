package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.CutterChecks
import dittocad.kernel.blend.carriedCuts
import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

class HopAtEndWorkTest {
    private fun slantedFilletedChannel(): Body {
        val draftRad = CHANNEL_DRAFT_DEG * PI / HALF_TURN_DEG
        val topX = CHANNEL_STEP_Y + (CHANNEL_HEIGHT - CHANNEL_FLOOR_Z) * sin(draftRad) / cos(draftRad)
        val profile = Profile(
            ProfileLoop.Path(
                Vec2(0.0, 0.0),
                listOf(
                    Segment.LineTo(Vec2(CHANNEL_WIDTH, 0.0)),
                    Segment.LineTo(Vec2(CHANNEL_WIDTH, CHANNEL_HEIGHT)),
                    Segment.LineTo(Vec2(topX, CHANNEL_HEIGHT)),
                    Segment.LineTo(Vec2(CHANNEL_STEP_Y, CHANNEL_FLOOR_Z)),
                    Segment.LineTo(Vec2(0.0, CHANNEL_FLOOR_Z)),
                    Segment.LineTo(Vec2(0.0, 0.0)),
                ),
            ),
        )
        val channel = Solids.extrude(
            profile,
            Frame(Vec3(-CHANNEL_HALF_LEN, 0.0, 0.0), Vec3.Y, Vec3.Z),
            2.0 * CHANNEL_HALF_LEN,
            "channel",
        ).orThrow()
        val insideCorner = channel.edges.single { edge ->
            edge.curve is Line && abs(edge.midpoint.y - CHANNEL_STEP_Y) < 1e-6 && abs(edge.midpoint.z - CHANNEL_FLOOR_Z) < 1e-6
        }
        val rounded = Blends.fillet(channel, listOf(insideCorner), CHANNEL_ROUND, "root").orThrow()
        val slantRad = CHANNEL_SLANT_DEG * PI / HALF_TURN_DEG
        val cutNormal = Vec3(cos(slantRad), 0.0, -sin(slantRad))
        val cutFrame = Frame.fromZ(Vec3.ZERO, cutNormal)
        val sliceBox = Solids.box(
            Vec3(SLICE_SIZE, SLICE_SIZE, SLICE_SIZE),
            "slant",
            Frame(
                cutFrame.origin - cutFrame.x * (SLICE_SIZE / 2.0) - cutFrame.y * (SLICE_SIZE / 2.0),
                cutFrame.x,
                cutFrame.y,
            ),
        ).orThrow()
        return Booleans.subtract(rounded, sliceBox, Tolerance.DEFAULT).orThrow()
    }

    @Test
    fun trimmedCarriedCutsSkipsUnacceptedClosuresAndScalesLocally() {
        fun measured(unrelated: Int): Pair<Long, Long> {
            val channel = slantedFilletedChannel()
            val boxes = (0 until unrelated).flatMap { i ->
                Solids.box(Vec3(1.0, 1.0, 1.0), "u$i", Frame(Vec3(OFFSET_X + i * SPACING, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow().faces
            }
            val stock = Body(channel.faces + boxes)
            val edge = stock.edges.single { e ->
                stock.facesOn(e).let { on ->
                    on.size == 2 &&
                        on.any { it.surface is Cylinder && it.name.value.startsWith("root[") } &&
                        on.any { it.surface is Plane && it.name.value.startsWith("slant.") }
                }
            }
            val closingsBefore = MoveWork.closings
            val boolsBefore = BooleanWork.runs
            val cuts = CutterChecks(stock, "f").carriedCuts(listOf(edge), FILLET_RADIUS, Tolerance.DEFAULT, trimmed = true)
            assertEquals(emptyList(), cuts)
            return (MoveWork.closings - closingsBefore) to (BooleanWork.runs - boolsBefore)
        }
        val small = measured(SMALL_DOC)
        assertEquals(0L, small.first, "trimmed carriedCuts should not run MadeUpEnds.off when neither candidate can stand")
        assertEquals(small, measured(LARGE_DOC))
    }

    private companion object {
        const val FILLET_RADIUS = 0.5
        const val HALF_TURN_DEG = 180.0
        const val CHANNEL_DRAFT_DEG = 7.0
        const val CHANNEL_SLANT_DEG = 10.0
        const val CHANNEL_WIDTH = 12.0
        const val CHANNEL_HEIGHT = 12.0
        const val CHANNEL_STEP_Y = 5.0
        const val CHANNEL_FLOOR_Z = 3.0
        const val CHANNEL_HALF_LEN = 12.0
        const val CHANNEL_ROUND = 2.0
        const val SLICE_SIZE = 40.0
        const val OFFSET_X = 100.0
        const val SPACING = 3.0
        const val SMALL_DOC = 10
        const val LARGE_DOC = 1_000
    }
}
