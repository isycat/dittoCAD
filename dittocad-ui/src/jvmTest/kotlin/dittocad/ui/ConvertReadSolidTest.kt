package dittocad.ui

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.ImportedFeature
import dittocad.model.document.RevolveFeature
import dittocad.model.document.SketchFeature
import dittocad.model.exchange.StepDocuments
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A solid read from a file, selected, is converted from the selection's actions, as one step: a turned one to a sketch
 * and a revolve, a prism to a sketch and an extrusion.
 */
class ConvertReadSolidTest {
    private val stepped = ProfileLoop.Path(
        Vec2(0.0, 0.0),
        listOf(
            Segment.LineTo(Vec2(0.0, 8.0)),
            Segment.LineTo(Vec2(20.0, 8.0)),
            Segment.LineTo(Vec2(20.0, 5.0)),
            Segment.LineTo(Vec2(45.0, 4.0)),
            Segment.LineTo(Vec2(45.0, 0.0)),
            Segment.LineTo(Vec2(0.0, 0.0)),
        ),
    )

    private val part = StepDocuments.read(
        StepExport.write(
            "shaft",
            listOf(
                StepSolid(
                    "shaft",
                    Solids.revolve(Profile(stepped), Frame.WORLD, Axis2(Vec2(0.0, 0.0), Vec2(1.0, 0.0)), 2 * PI, "S").orThrow(),
                ),
            ),
            "",
        ),
        "shaft.step",
    ).document.parts.single()

    @Test
    fun aTurnedSolidReadFromAFileConvertsToASketchAndARevolveAsOneStep() {
        val session = Session(part, "shaft")
        val workspace = Workspace(session)
        val volume = { session.evaluation.bodies.values.sumOf { MassProperties.of(it).volume } }
        val before = volume()
        val shaft = part.features.single().id
        session.view.select(Selection.Feature(shaft))
        assertEquals(CONVERT_TO_REVOLVE, workspace.commands.first { it.id == CONVERT }.lookIn(workspace).title)
        assertTrue(workspace.runCommand(CONVERT))
        assertIs<RevolveFeature>(session.part.feature(shaft).definition)
        assertEquals(1, session.part.features.count { it.definition is SketchFeature })
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(before, volume(), 1e-9 * before)
        session.undo()
        assertIs<ImportedFeature>(session.part.feature(shaft).definition, "one step")
    }

    @Test
    fun aBlockReadFromAFileConvertsToASketchAndAnExtrusion() {
        val block = StepDocuments.read(
            StepExport.write("block", listOf(StepSolid("block", Solids.box(Vec3(30.0, 20.0, 5.0), "B").orThrow())), ""),
            "block.step",
        ).document.parts.single()
        val session = Session(block, "block")
        val workspace = Workspace(session)
        session.view.select(Selection.Feature(block.features.single().id))
        assertEquals(CONVERT_TO_EXTRUSION, workspace.commands.first { it.id == CONVERT }.lookIn(workspace).title)
        assertTrue(workspace.runCommand(CONVERT))
        assertIs<ExtrudeFeature>(session.part.feature(block.features.single().id).definition)
        assertEquals(emptyList(), session.evaluation.problems)
    }
}
