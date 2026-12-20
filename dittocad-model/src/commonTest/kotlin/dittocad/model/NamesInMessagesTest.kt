package dittocad.model

import dittocad.exchange.archive.PackedText
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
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
import dittocad.model.document.ImportedFeature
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
import dittocad.model.evaluation.FaceLetters
import dittocad.model.evaluation.Names
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.Side
import dittocad.model.evaluation.pieceId
import dittocad.numbers.Message
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every message a user reads names features, volumes and faces by their names, never by their ids (regression case 262). */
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
        val round = listOf("first", "second").all { name -> said.any { "acts on \"$name\"" in it } }
        assertTrue(round, "a loop names its way round: $said")
        // UX-33: a face no longer there named only in words; one there that only a number would say, by its letter.
        assertTrue(said.none { "hole 4" in it || "side 1" in it }, "no face by a number: $said")
        assertTrue(said.any { it.startsWith("face A cannot be cut") && "curved" in it }, "a face the kernel names, by its letter: $said")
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

    /**
     * Report 400: a name holds any characters, dots among them. A file's solid `Enlèv. mat.-Extru.19` is named whole in
     * every message, never cut at its first dot to `Enlèv`; so is a script's volume with dots, spaces and dashes.
     */
    @Test
    fun namesWithDotsSpacesAccentsAndDashesAreNamedWhole() {
        val solid = "Enlèv. mat.-Extru.19"
        val (imported, file) = Part().adding(solid, ImportedFeature("wabeco.step", PackedText.of("ISO-10303-21;\nHEADER;")))
        val face = "${file.value}/$solid.face47"
        assertEquals("face 48 of \"$solid\"", Names.ofFace(imported, face))
        assertEquals("face 48 of \"$solid\"", Names.ofFace(imported, "$face~[F3.side1]#0"))
        assertEquals("other half of face 48 of \"$solid\"", Names.ofFace(imported, "$face.half"))
        // A face the file named itself, on the feature that read it.
        assertEquals("\"Face. à droite-2\" of \"$solid\"", Names.ofFace(imported, "${file.value}/Face. à droite-2"))
        // A whole file's solid, named as the file names it.
        val whole = Part().adding("assembly.step", ImportedFeature("assembly.step")).first
        assertEquals("face 1 of \"Pièce 1.2\"", Names.ofFace(whole, "F1/Pièce 1.2.face0"))
        assertEquals("Pièce 1.2", Names.ofBody(whole, BodyId("F1/Pièce 1.2")))

        // A script's volume with dots, spaces and dashes in its name.
        val part = Part().adding("block", block).first
        assertEquals("top of \"lid v2.1-b é\"", Names.ofFace(part, "F1/lid v2.1-b é.box0.top"))
        assertEquals("side 3 of \"lid.2\"", Names.ofFace(part, "F1/lid.2.pattern1.2.lid.2.box0.side2~[F3.side1]#0"))

        // A press of the file's face, evaluated: what it says names the face by a letter shown on it, never by a number.
        val pressed = imported.adding("press", FaceMoveFeature(FaceReference(face), "2 mm")).first
        val problems = Evaluator().evaluate(pressed).problems
        val said = problems.flatMap { listOfNotNull(it.message, it.remedy) }
        assertTrue(said.none { "\"Enlèv\"" in it || "face 48" in it }, "never cut at a dot, never a number: $said")
        val listed = Problem(Message.of("$face cannot move"), FeatureId("F2"), faces = listOf(FaceName(face)))
        assertEquals("face A cannot move", Names.inProblem(imported, listed).message)

        // Named in the kernel's own words, listed nowhere: as the window says a face it cannot draw.
        val drawn = Problem(Message.of("$face~[F3.side1]#0 cannot be drawn: the body's loop meets ${file.value}/$solid.face3"))
        val named = Names.inProblem(imported, drawn)
        assertEquals("face A cannot be drawn: the volume's loop meets face B", named.message)
        assertEquals(
            listOf("A" to FaceName("$face~[F3.side1]#0"), "B" to FaceName("${file.value}/$solid.face3")),
            FaceLetters.letteredFaces(named),
            "each letter the face it is shown on",
        )
        // A name put in is never read again as a face's: a volume called "P1.2" stays so.
        val dotted = Part().adding("P1.2", block).first
        val met = Names.inMessage(dotted, Message.of("F1.top meets nothing"), listOf(FaceName("F1.top")))
        assertEquals("top of \"P1.2\" meets nothing", met.toString())
    }

    /**
     * The kernel's words are said in the user's: a volume, never a body or a solid; a fillet's problem says fillet and a
     * chamfer's chamfer, never blend; a name in quotes stays as it is.
     */
    @Test
    fun kernelWordsAreSaidInTheUsersWords() {
        val kernel = "the blend produced an invalid solid: two blends' seam misses a body's face"
        assertEquals(
            "the fillet produced an invalid volume: two fillets' seam misses a volume's face",
            Names.inWords(kernel, BlendShape.FILLET),
        )
        assertEquals(
            "an edge to chamfer is not an edge of the volume",
            Names.inWords("an edge to blend is not an edge of the body", BlendShape.CHAMFER),
        )
        assertEquals(
            "fillets and chamfers meeting at a corner of three faces; filleted or chamfered edges",
            Names.inWords("blends of both kinds meeting at a corner of three faces; blended edges", null),
        )
        assertEquals("Volumes pass \"Solid body 1\"", Names.inWords("Bodies pass \"Solid body 1\"", null))

        // A fillet the kernel refuses says so in its own words, read through every message a feature's problem is said in.
        val part = Part().adding("plate", block).first.adding("round", BlendFeature(emptyList(), "1 mm", BlendShape.FILLET)).first
        val said = Names.inProblem(part, Problem(Message.of("no edge to blend in the body"), FeatureId("F2"))).message
        assertEquals("no edge to fillet in the volume", said)
    }

    @Test
    fun aFaceABlendMadeIsNamedByTheBlendAndTheFacesItLiesBetween() {
        val part = Part().adding(
            "block",
            block,
        ).first.adding("corner", BlendFeature(emptyList(), "2 mm", faces = listOf(FaceReference("F1.top")))).first
            .adding("edge", BlendFeature(emptyList(), "1 mm", BlendShape.CHAMFER, faces = listOf(FaceReference("F1.top")))).first
        assertEquals(
            "round of \"corner\" between side 1 of \"block\" and side 2 of \"block\"",
            Names.ofFace(part, "F2[F1.side0|F1.side1]"),
        )
        assertEquals(
            "bevel of \"edge\" between top of \"block\" and round of \"corner\" between side 1 of \"block\" and side 2 of \"block\"",
            Names.ofFace(part, "F3[F1.top|F2[F1.side0|F1.side1]]"),
        )
        val said = Names.inMessage(part, Message.of("in place of F3[F1.top|F2[F1.side0|F1.side1]] there"))
        assertTrue(said.texts.none { "[" in it || "F1" in it }, "$said")
    }

    /**
     * UX-33: a failure names a face a user cannot find by a number by a letter the viewport shows on it, the same face by
     * the same letter in what it says and in how to fix it; a face named in words stays so. Named twice, as the
     * evaluation and then the window name it, it says the same.
     */
    @Test
    fun aFailureLettersTheFacesItCannotNameInWords() {
        val part = Part().adding("plate", block).first
        val kernel = Problem(
            "the edge between F1.side0 and F1.side1 would cross the edge between F1.side0 and F1.top",
            FeatureId("F1"),
            faces = listOf(FaceName("F1.top"), FaceName("F1.side1")),
            remedy = "move F1.side1 less far",
        )
        val named = Names.inProblem(part, kernel)
        assertEquals("the edge between face A and face B would cross the edge between face A and top of \"plate\"", named.message)
        assertEquals("move face B less far", named.remedy)
        assertEquals(listOf(FaceName("F1.side0"), FaceName("F1.side1"), FaceName("F1.top")), named.faces, "lettered first, then the rest")
        assertEquals(listOf("A" to FaceName("F1.side0"), "B" to FaceName("F1.side1")), FaceLetters.letteredFaces(named))
        assertEquals(named, Names.inProblem(part, named), "named again, the same")
        assertEquals(listOf("A", "Z", "AA", "AZ", "BA"), listOf(0, 25, 26, 51, 52).map(FaceLetters::letterOf))
    }
}
