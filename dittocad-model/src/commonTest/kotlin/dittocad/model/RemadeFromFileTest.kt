package dittocad.model

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.TurnedSections
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureConversion
import dittocad.model.document.Part
import dittocad.model.document.RevolveFeature
import dittocad.model.document.ShellFeature
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.remadeAsFeatures
import dittocad.model.exchange.StepDocuments
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A solid read from a file is made again as the features that make it: a prism as a sketch of its section and an
 * extrusion, a solid whose every face turns about one axis as a sketch of its half section and a revolve. The same
 * volume, every face where the file's lay, and what read the file's faces reading the new ones.
 */
class RemadeFromFileTest {
    /** A shaft: a chamfered end, a step down with a rounded foot, a domed end, the axis closing it. */
    private val shaft = ProfileLoop.Path(
        Vec2(0.0, 0.0),
        listOf(
            Segment.LineTo(Vec2(0.0, 9.0)),
            Segment.LineTo(Vec2(1.0, 10.0)),
            Segment.LineTo(Vec2(30.0, 10.0)),
            Segment.LineTo(Vec2(30.0, 7.0)),
            Segment.ArcTo(Vec2(31.0, 6.0), Vec2(31.0, 7.0), true),
            Segment.LineTo(Vec2(60.0, 6.0)),
            Segment.ArcTo(Vec2(66.0, 0.0), Vec2(60.0, 0.0), false),
            Segment.LineTo(Vec2(0.0, 0.0)),
        ),
    )

    /** Stepped shafts, the second step tapering away from the first (a cone whose axis runs against the shaft's). */
    private val tapered = ProfileLoop.Path(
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

    // Tilted and off the origin, as a file places a part of an assembly.
    private val tilted = Frame(Vec3(5.0, -3.0, 12.0), Vec3(0.6, 0.8, 0.0), Vec3(-0.8 * sqrt(0.5), 0.6 * sqrt(0.5), sqrt(0.5)))

    private fun fileOf(body: Body): Part {
        val text = StepExport.write("part", listOf(StepSolid("part", body)), "")
        return StepDocuments.read(text, "part.step").document.parts.single()
    }

    private fun turnedFile(loop: ProfileLoop.Path = shaft): Part =
        fileOf(Solids.revolve(Profile(loop), tilted, Axis2(Vec2(0.0, 0.0), Vec2(1.0, 0.0)), 2 * PI, "S").orThrow())

    private fun bodyOf(part: Part): Body = Evaluator().evaluate(part).also { evaluation ->
        assertEquals(emptyList(), evaluation.problems)
    }.bodies.values.single()

    @Test
    fun aTurnedSolidReadFromAFileIsMadeAgainAsASketchAndARevolveOfItExactly() = listOf(shaft, tapered).forEach { loop ->
        val turnedFile = turnedFile(loop)
        val read = bodyOf(turnedFile)
        val imported = turnedFile.features.single().id
        val remade = assertIs<FeatureConversion.Done>(turnedFile.remadeAsFeatures(imported)).part
        assertIs<RevolveFeature>(remade.feature(imported).definition, "the volume keeps its feature")
        assertEquals(1, remade.features.count { it.definition is SketchFeature }, "its half section, a sketch")
        val made = bodyOf(remade)
        assertEquals(emptyList(), BodyCheck.findings(made))
        assertEquals(read.faces.size, made.faces.size)
        assertTrue(TurnedSections.matched(read, made, 1e-9).values.all { it != null }, "every face lies where the file's lay")
        assertTrue(abs(read.properties.volume - made.properties.volume) <= 1e-9 * read.properties.volume, "the same volume")
        assertEquals(remade, DocumentFormat.decode(DocumentFormat.encode(Document.of(remade))).parts.single(), "reads back as written")
    }

    @Test
    fun aFeatureReadingAFaceOfTheFileReadsTheRevolvesFaceThatLiesThere() {
        val turnedFile = turnedFile()
        val read = bodyOf(turnedFile)
        val imported = turnedFile.features.single().id
        // The flat end square to the axis at the chamfered end, opened by a shell.
        val end = read.faces.single { face ->
            (face.surface as? Plane)?.let { abs(it.frame.origin.minus(tilted.origin) dot tilted.x) < 1e-9 } == true
        }
        val shelled = turnedFile.adding(
            "Shell",
            ShellFeature("1 mm", listOf(FaceReference(end.name.value)), listOf(BodyId.of(imported))),
        ).first
        val before = bodyOf(shelled).properties.volume
        val remade = assertIs<FeatureConversion.Done>(shelled.remadeAsFeatures(imported)).part
        val opened = (remade.features.single { it.definition is ShellFeature }.definition as ShellFeature).open.single()
        assertTrue(opened.value != end.name.value && opened.value.startsWith(imported.value), "renamed: $opened")
        assertTrue(abs(before - bodyOf(remade).properties.volume) <= 1e-9 * before, "the shell opens the same end")
    }

    @Test
    fun aBoxIsAnExtrusionAndAHalfTurnedShaftIsRefusedSayingWhy() {
        val block = fileOf(Solids.box(Vec3(10.0, 20.0, 30.0), "B").orThrow())
        assertIs<ExtrudeFeature>(
            assertIs<FeatureConversion.Done>(block.remadeAsFeatures(block.features.single().id)).part.features.first().definition,
        )
        // The shaft turned half a turn: its ends are flat faces through the axis.
        val half = fileOf(Solids.revolve(Profile(shaft), Frame.WORLD, Axis2(Vec2(0.0, 0.0), Vec2(1.0, 0.0)), PI, "H").orThrow())
        val refused = assertIs<FeatureConversion.Refused>(half.remadeAsFeatures(half.features.single().id))
        assertTrue("neither a prism" in refused.reason, refused.reason)
    }

    @Test
    fun aPlateReadFromAFileIsMadeAgainAsASketchAndAnExtrusionOfItExactly() {
        val outline = ProfileLoop.Path(
            Vec2(0.0, 0.0),
            listOf(
                Segment.LineTo(Vec2(40.0, 0.0)),
                Segment.LineTo(Vec2(40.0, 15.0)),
                Segment.ArcTo(Vec2(35.0, 20.0), Vec2(35.0, 15.0), true),
                Segment.LineTo(Vec2(0.0, 20.0)),
                Segment.LineTo(Vec2(0.0, 0.0)),
            ),
        )
        val hole = ProfileLoop.Round(Vec2(12.0, 10.0), 4.0, counterclockwise = false)
        val file = fileOf(Solids.extrude(Profile(outline, listOf(hole)), tilted, 6.0, "P").orThrow())
        val read = bodyOf(file)
        val plate = file.features.single().id
        val wall = read.faces.first { it.surface is Plane && abs((it.surface as Plane).frame.z dot tilted.z) < 1e-9 }
        val shelled = file.adding("Shell", ShellFeature("1 mm", listOf(FaceReference(wall.name.value)), listOf(BodyId.of(plate)))).first
        val before = bodyOf(shelled).properties.volume
        val remade = assertIs<FeatureConversion.Done>(shelled.remadeAsFeatures(plate)).part
        val extrusion = assertIs<ExtrudeFeature>(remade.feature(plate).definition)
        assertEquals("6 mm", extrusion.distance, "its thickness as plainly as the file gives it")
        val made = bodyOf(remade.copy(features = remade.features.filter { it.definition !is ShellFeature }))
        assertEquals(emptyList(), BodyCheck.findings(made))
        assertTrue(TurnedSections.matched(read, made, 1e-9).values.all { it != null }, "every face lies where the file's lay")
        assertTrue(abs(read.properties.volume - made.properties.volume) <= 1e-9 * read.properties.volume, "the same volume")
        assertTrue(abs(before - bodyOf(remade).properties.volume) <= 1e-9 * before, "the shell opens the same wall")
    }
}
