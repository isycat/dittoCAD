package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.ChainCut
import dittocad.kernel.blend.CutterChecks
import dittocad.kernel.blend.MadeUpEndsWork
import dittocad.kernel.blend.VaryingSection
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.carriedBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ExposedContactTest {
    private val fit = Tolerance.DEFAULT
    private val radius = 0.5

    private fun plate(): Body {
        val start = Vec2(0.0, 0.0)
        val curve = BSplineCurve(
            2,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(Vec3(8.0, 8.0, 0.0), Vec3(4.0, 9.0, 0.0), Vec3(0.0, 8.0, 0.0)),
        )
        val loop = ProfileLoop.Path(
            start,
            listOf(
                Segment.LineTo(Vec2(8.0, 0.0)),
                Segment.LineTo(Vec2(8.0, 8.0)),
                Segment.CurveTo(Vec2(0.0, 8.0), curve),
                Segment.LineTo(start),
            ),
        )
        return Solids.extrude(Profile(loop), Frame.WORLD, 3.0, "plate").orThrow()
    }

    @Test
    fun theCutterCannotStandInForTheFaceAlongTheRound() {
        val plate = plate()
        val edge = plate.edges.first { it.curve is BSplineCurve }
        val uses = plate.usesOf.getValue(edge)
        val sides = uses.single { it.second.forward }.first to uses.single { !it.second.forward }.first
        val section = assertNotNull(VaryingSection.rolled(edge, sides, radius, "round", fit))
        val name = FaceName("round[plate.top|plate.side2]")
        val tool = ChainCut(listOf(section), listOf(name), false, null, fit, fitSplines = false).cutter()
        val counts = listOf(10, 1_000).map { count ->
            val stock = Body((1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2.0), "far$it").faces })
            val exposed = carriedBody(stock, emptyMap(), tool.faces)
            val before = MadeUpEndsWork.rails
            val result = outcomeOf { CutterChecks(stock, "round").checked(exposed) }
            val failure = assertIs<Outcome.Failed>(result).failure
            assertTrue("loses contact" in failure.message)
            assertTrue(name in failure.faces)
            MadeUpEndsWork.rails - before
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun theRoundMayMeetTheActualWall() {
        val plate = plate()
        val edge = plate.edges.first { it.curve is BSplineCurve }
        val made = Blends.filletMade(plate, listOf(edge), radius, "round").orThrow()
        assertTrue(BodyCheck.findings(made).isEmpty())
        assertTrue(made.faces.any { it.name.value.startsWith("round[") })
    }
}
