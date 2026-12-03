package dittocad.ui

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.Twist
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
        val volume = { session.evaluation.solids.values.sumOf { MassProperties.of(it).volume } }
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

    @Test
    fun aDrilledShaftReadFromAFileConvertsToARevolveAndAnExtrusionCuttingIt() {
        val shaft = Solids.revolve(Profile(stepped), Frame.WORLD, Axis2(Vec2(0.0, 0.0), Vec2(1.0, 0.0)), 2 * PI, "S").orThrow()
        val drill = Solids.cylinder(2.0, 40.0, "D", Frame(Vec3(10.0, -20.0, 0.0), Vec3.Z, Vec3.X)).orThrow()
        val drilled = StepDocuments.read(
            StepExport.write("shaft", listOf(StepSolid("shaft", Booleans.subtract(shaft, drill).orThrow())), ""),
            "shaft.step",
        ).document.parts.single()
        val session = Session(drilled, "shaft")
        val workspace = Workspace(session)
        val before = session.evaluation.solids.values.sumOf { MassProperties.of(it).volume }
        session.view.select(Selection.Feature(drilled.features.single().id))
        assertEquals(CONVERT_TO_REVOLVE_AND_EXTRUSIONS, workspace.commands.first { it.id == CONVERT }.lookIn(workspace).title)
        assertEquals(CONVERT_TO_REVOLVE_AND_EXTRUSIONS, session.convertTip(), "the inspector's Convert says so too")
        assertTrue(workspace.runCommand(CONVERT))
        assertEquals(1, session.part.features.count { it.definition is ExtrudeFeature })
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(before, session.evaluation.solids.values.sumOf { MassProperties.of(it).volume }, 1e-9 * before)
    }

    @Test
    fun aBlockWithAPointedHoleReadFromAFileConvertsToAnExtrusionAndARevolveCuttingIt() {
        val block = Solids.box(Vec3(40.0, 20.0, 10.0), "K").orThrow()
        val point = listOf(Segment.LineTo(Vec2(9.8, 0.0)), Segment.LineTo(Vec2(0.0, 0.0)))
        val hole = ProfileLoop.Path(Vec2(0.0, 0.0), listOf(Segment.LineTo(Vec2(0.0, 3.0)), Segment.LineTo(Vec2(8.0, 3.0))) + point)
        val drill = Solids.revolve(
            Profile(hole),
            Frame(Vec3(12.0, 10.0, 12.0), Vec3(0.0, 0.0, -1.0), Vec3.X),
            Axis2(Vec2(0.0, 0.0), Vec2(1.0, 0.0)),
            2 * PI,
            "D",
        )
            .orThrow()
        val read = StepDocuments.read(
            StepExport.write("block", listOf(StepSolid("block", Booleans.subtract(block, drill).orThrow())), ""),
            "block.step",
        ).document.parts.single()
        val session = Session(read, "block")
        val workspace = Workspace(session)
        val before = session.evaluation.solids.values.sumOf { MassProperties.of(it).volume }
        session.view.select(Selection.Feature(read.features.single().id))
        assertEquals(CONVERT_TO_EXTRUSIONS_AND_REVOLVES, session.convertTip())
        assertTrue(workspace.runCommand(CONVERT))
        assertEquals(1, session.part.features.count { it.definition is RevolveFeature })
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(before, session.evaluation.solids.values.sumOf { MassProperties.of(it).volume }, 1e-9 * before)
    }

    @Test
    fun aTwistedBarReadFromAFileSaysWhyItCannotBeConvertedAndIsNotOffered() {
        val bar = Solids.twisted(Profile.rectangle(10.0, 4.0), Frame.WORLD, listOf(Twist(30.0, PI / 2)), "T").orThrow()
        val read = StepDocuments.read(StepExport.write("bar", listOf(StepSolid("bar", bar)), ""), "bar.step").document.parts.single()
        val session = Session(read, "bar")
        val workspace = Workspace(session)
        session.view.select(Selection.Feature(read.features.single().id))
        assertEquals(
            "$CANNOT_BE_CONVERTED: 4 faces of it are curved freely, not flat, round, conical, a ball or a ring, and no sketch draws them",
            session.convertTip(),
        )
        assertTrue(!workspace.available(CONVERT), "not in the menu, where only what can run is")
    }
}
