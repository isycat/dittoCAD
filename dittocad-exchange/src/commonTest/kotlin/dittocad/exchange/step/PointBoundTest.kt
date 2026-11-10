package dittocad.exchange.step

import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Other systems bound a cone at its apex with a VERTEX_LOOP, as a drill point's: the kernel's own cone needs no bound
 * there, so the point is read as the surface gathering to it. A lone point elsewhere bounds nothing and is refused.
 */
class PointBoundTest {
    /** A cone 10 high on a disc of radius 4, turned whole about the y axis: its apex at (0, 10, 0). */
    private val cone = Solids.revolve(
        Profile(ProfileLoop.Path(Vec2(0.0, 0.0), listOf(Vec2(4.0, 0.0), Vec2(0.0, 10.0), Vec2(0.0, 0.0)).map(Segment::LineTo))),
        Frame.WORLD,
        Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
        2 * PI,
        "cone",
    ).orThrow()

    private val written = StepExport.write("cone", listOf(StepSolid("cone", cone)), "2026-11-10T00:00:00")

    /** [written] with a VERTEX_LOOP at [x], [y], [z] added to the bounds of the face on the cone. */
    private fun withPointAt(x: Double, y: Double, z: Double): String {
        val face = Regex("""(#\d+)=ADVANCED_FACE\('([^']*)',\(([^)]*)\),(#\d+),""").findAll(written)
            .single { match -> Regex("""${match.groupValues[4]}=CONICAL_SURFACE""").containsMatchIn(written) }
        val point = "#9001=CARTESIAN_POINT('',(${StepWriter.real(x)},${StepWriter.real(y)},${StepWriter.real(z)}));\n" +
            "#9002=VERTEX_POINT('',#9001);\n#9003=VERTEX_LOOP('',#9002);\n#9004=FACE_BOUND('',#9003,.T.);\n"
        val bounded = face.value.replace("(${face.groupValues[3]})", "(${face.groupValues[3]},#9004)")
        return written.replace(face.value, bounded).replace("ENDSEC;\nEND-ISO", "${point}ENDSEC;\nEND-ISO")
    }

    @Test
    fun aConeBoundedAtItsApexReadsAsTheCone() {
        val read = StepImport.read(withPointAt(0.0, 10.0, 0.0)).single()
        assertEquals(emptyList(), read.findings)
        assertEquals(cone.faces.size, read.body.faces.size)
        val (before, after) = MassProperties.of(cone).volume to MassProperties.of(read.body).volume
        assertTrue(kotlin.math.abs(before - after) <= 1e-12 * before, "$before mm³ became $after mm³")
    }

    @Test
    fun aLonePointOffTheApexIsRefused() {
        val failure = assertFailsWith<StepException> { StepImport.read(withPointAt(2.0, 5.0, 0.0)) }
        assertTrue("lone point" in failure.message.orEmpty(), failure.message)
    }
}
