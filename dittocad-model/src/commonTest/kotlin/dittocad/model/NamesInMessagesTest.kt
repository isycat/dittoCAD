package dittocad.model

import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveFeature
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.document.TargetMode
import dittocad.model.document.TargetScope
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.Names
import dittocad.model.evaluation.Side
import dittocad.model.evaluation.pieceId
import dittocad.numbers.Message
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every message a user reads names features, volumes and faces by their names, never by their ids (owner report 262). */
class NamesInMessagesTest {
    private val block = ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "10 mm"), "10 mm")

    /** A part whose features each fail for want of something they read, the things there named and the rest gone. */
    private fun broken(): Part {
        var part = Part()
        fun add(name: String, definition: FeatureDefinition, suppressed: Boolean = false): FeatureId {
            val (next, id) = part.adding(name, definition)
            part = if (suppressed) next.updating(id) { it.copy(suppressed = true) } else next
            return id
        }
        val plate = add("plate", block)
        val outline = add("outline", SketchFeature(SketchDefinition()), suppressed = true)
        val deck =
            add("deck", ConstructionFeature(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "40 mm"))), suppressed = true)
        add("swept", ExtrudeFeature(ProfileDefinition.Sketched(outline), "5 mm"))
        add("turned", RevolveFeature(ProfileDefinition.Sketched(outline)))
        add("raised", block.copy(extent = Extent.UpTo(deck), operation = Operation.Cut()))
        add("reflected", MirrorFeature(plate, PlaneReference.Construction(deck)))
        add("repeated", PatternFeature(plate, Placement.Path(outline, emptyList())))
        add("copied", MirrorFeature(plate, body = BodyId("F42")))
        add("pressed", FaceMoveFeature(FaceReference("F1.side9"), "2 mm"))
        add("grown", ExtrudeFeature(ProfileDefinition.Face(FaceLink(BodyId("F1"), "F1.hole3.side0")), "2 mm"))
        add("lifted", block.copy(extent = Extent.UpToFace(FaceLink(BodyId("F1"), "F1.hole3.side0")), operation = Operation.Cut()))
        val can = add("can", ExtrudeFeature(ProfileDefinition.Circle("5 mm"), "10 mm", origin = listOf("50 mm", "0 mm", "0 mm")))
        // The kernel's own message, which names the curved face a press of 6 mm would close up.
        add("rolled", FaceMoveFeature(FaceReference("${can.value}.side0"), "-6 mm"))
        val first = FeatureId("F${part.nextFeature}")
        val second = FeatureId("F${part.nextFeature + 1}")
        val listing = { other: FeatureId -> Operation.Cut(TargetScope(TargetMode.LISTED, include = listOf(BodyId(other.value)))) }
        add("first", block.copy(operation = listing(second)))
        add("second", block.copy(operation = listing(first)))
        return part
    }

    @Test
    fun noProblemNamesAnIdAndThoseThereAreNamedByTheirNames() {
        val problems = Evaluator().evaluate(broken()).problems
        val said = problems.flatMap { listOfNotNull(it.message, it.remedy) }
        assertTrue(problems.size >= 10, "every broken feature says why: $said")
        val ids = Regex("""\b[FPE]\d+\b""")
        assertEquals(emptyList(), said.filter { ids.containsMatchIn(it) }, "messages naming ids")
        assertTrue(said.any { "\"outline\"" in it }, "a sketch there is named: $said")
        assertTrue(said.any { "\"deck\"" in it }, "a plane there is named: $said")
        assertTrue(said.any { "\"first\"" in it && "\"second\"" in it }, "a cycle names its features: $said")
        assertTrue(said.any { "hole 4 side 1 of \"plate\"" in it }, "a face by its place on its feature: $said")
        assertTrue(said.any { "side 1 of \"can\"" in it && "curved" in it }, "a face the kernel names, by its place: $said")
    }

    @Test
    fun volumesAndFacesAreNamedAsTheUserKnowsThem() {
        val part = Part().adding("block", block).first.adding("plane", ConstructionFeature(Datum.Plane())).first
        val plane = FeatureId("F2")
        assertEquals("block", Names.ofBody(part, BodyId("F1")))
        assertEquals("block behind", Names.ofBody(part, pieceId(plane, BodyId("F1"), Side.BEHIND, 1)))
        assertEquals("block in front 2", Names.ofBody(part, pieceId(plane, BodyId("F1"), Side.IN_FRONT, 2)))
        assertEquals("top of \"block\"", Names.ofFace(part, "F1.top"))
        assertEquals("side 1 of \"block\"", Names.ofFace(part, "F1.side0~[F3.side1]#0"))
        assertEquals("cut of \"plane\"", Names.ofFace(part, "F2.cut"))
        // A script's face by the volume it declared, never by its own names for its primitives.
        assertEquals("top of \"lid\"", Names.ofFace(part, "F1/lid.box0.top"))
        assertEquals("side 3 of \"lid\"", Names.ofFace(part, "F1/lid.pattern1.2.lid.box0.side2~[F3.side1]#0"))
        val kernel = Message.of("the ball does not fit between F1.top and F1.side0~[F3.side1]#0 all along the edge")
        assertEquals(
            "the ball does not fit between top of \"block\" and side 1 of \"block\" all along the edge",
            Names.inMessage(part, kernel).toString(),
            "faces a kernel message names, listed or not",
        )
    }
}
