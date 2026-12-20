package dittocad.ui

import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.DraftFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ShellFeature
import dittocad.model.evaluation.blendSidesOf
import dittocad.model.evaluation.makerOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What a feature made, selected whole (a double click on its face), is what stands of it in the edit context: its own
 * faces there, and the faces of every edge treatment after it that took one of them over whole or lies between two of
 * them; never a face the edit context no longer has (owner, 2026-11-24). Fillets and chamfers alike.
 */
class BlendsStandInTest {
    // A tray: a box hollowed open at the top, a round from its floor up its end wall taller than the wall leaves (so
    // the end wall is gone), and rounds along its floor's other edges.
    private fun tray(shape: BlendShape): Pair<Session, FeatureId> {
        val box = FeatureId("F1")
        // All in one element, as the reference door handle is.
        val (grouped, element) = Part().addingElement("handle")
        var part = grouped.adding("box", ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "30 mm"), "20 mm"), element = element).first
        val (shelled, shell) = part.adding(
            "Shell",
            ShellFeature("2 mm", open = listOf(FaceReference("${box.value}.top"))),
            element = element,
        )
        part = shelled
        val inside = { role: String -> FaceReference("${shell.value}.${box.value}.$role") }
        part =
            part.adding(
                "end",
                BlendFeature(listOf(EdgeReference(inside("bottom"), inside(END_WALL))), "18 mm", shape),
                element = element,
            ).first
        val floorEdges = SIDE_WALLS.map { EdgeReference(inside("bottom"), inside(it)) }
        part = part.adding("floor", BlendFeature(floorEdges, "3 mm", shape), element = element).first
        return Session(part, "tray") to shell
    }

    private fun lit(session: Session, feature: FeatureId) = highlightedFaces(session, Selection.Feature(feature))

    @Test
    fun aShellSelectedLightsTheBlendsThatTookOverOrLieBetweenItsFaces() {
        BlendShape.entries.forEach { shape ->
            val (session, shell) = tray(shape)
            assertEquals(emptyList(), session.evaluation.problems, "$shape: the tray is made")
            val shown = session.view.shown.faces
            val names = shown.map { it.face.name.value }
            assertTrue("${shell.value}.F1.$END_WALL" !in names, "$shape: the end wall is taken up whole by the round from the floor")
            val lit = lit(session, shell)
            val blends = shown.filter { blendSidesOf(it.face.name) != null && makerOf(it.face.name) != shell }
            // Every blend's face here lies between the shell's inside faces, or took one of them over whole.
            assertEquals(blends.toSet(), lit.filter { it in blends }.toSet(), "$shape: every blend inside the tray lit with the shell")
            assertTrue(lit.any { makerOf(it.face.name) == shell }, "$shape: the shell's own faces lit")
            assertTrue(lit.all { it in shown }, "$shape: only faces the edit context has")
        }
    }

    @Test
    fun aBlendOnARimOfTheShellAndAFaceOfAnotherIsNotTheShells() {
        val (session, shell) = tray(BlendShape.CHAMFER)
        val rim = session.view.shown.faces.first { it.face.name.value == "${shell.value}.F1.side1" }
        val top = session.view.shown.faces.first { it.face.name.value.startsWith("F1.top") }
        val edge = EdgeReference(FaceReference(top.face.name.value), FaceReference(rim.face.name.value))
        session.add("rim", BlendFeature(listOf(edge), "0.4 mm", BlendShape.CHAMFER))
        val chamfer = session.part.features.last().id
        assertEquals(emptyList(), session.evaluation.problems)
        // The inside wall it chamfers is still there, lit for the shell; the chamfer between it and the box's top is not.
        val lit = lit(session, shell)
        assertTrue(lit.any { it.face.name.value.startsWith("${shell.value}.F1.side1") }, "the inside wall lit")
        assertTrue(lit.none { makerOf(it.face.name) == chamfer }, "the rim's chamfer is between the shell and the box")
    }

    @Test
    fun aBlendSelectedLightsItsOwnFacesNotThoseOfABlendBesideIt() {
        val (session, shell) = tray(BlendShape.FILLET)
        val end = session.part.features.first { it.name == "end" }.id
        val lit = lit(session, end)
        assertTrue(lit.isNotEmpty())
        assertTrue(
            lit.all {
                makerOf(it.face.name) == end
            },
            "only the round from the floor up the end, not the floor's: ${lit.map { it.face.name }}",
        )
        assertTrue(lit.all { makerOf(it.face.name) != shell })
    }

    @Test
    fun anElementSelectedLightsTheBlendsInsideItAsItsFeaturesDo() {
        val (session, shell) = tray(BlendShape.FILLET)
        val element = session.part.features.first { it.id == shell }.element
        val all = session.view.shown.faces.toSet()
        assertEquals(all, highlightedFaces(session, Selection.Element(checkNotNull(element))).toSet(), "every face, the blends too")
    }

    @Test
    fun aDraftSelectedLightsTheRoundsBetweenTheFacesItTilts() {
        var part = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
        val sides = listOf("F1.side0", "F1.side1").map(::FaceReference)
        val (drafted, draft) = part.adding("draft", DraftFeature(sides, "5 deg"))
        part = drafted.adding("round", BlendFeature(listOf(EdgeReference(sides[0], sides[1])), "3 mm")).first
        val session = Session(part, "block")
        assertEquals(emptyList(), session.evaluation.problems)
        val round = session.part.features.last().id
        val lit = lit(session, draft).map { it.face.name }
        assertTrue(lit.any { makerOf(it) == round }, "the round between two tilted sides: $lit")
        assertTrue(
            lit.containsAll(
                sides.map {
                    FaceName(it.value)
                }.filter { name -> session.view.shown.faces.any { it.face.name == name } },
            ),
        )
    }

    @Test
    fun aBlendsFaceNamesTheFacesItLiesBetween() {
        assertEquals(
            listOf(FaceName("F4.F2.side1"), FaceName("F9[F4.F2.bottom|F4.F2.side0]")),
            blendSidesOf(FaceName("F10[F4.F2.side1|F9[F4.F2.bottom|F4.F2.side0]]")),
        )
        assertEquals(3, blendSidesOf(FaceName("F5[a|b|c].end"))?.size, "a corner's three")
        assertEquals(2, blendSidesOf(FaceName("F5[a|b]~[F7]#1"))?.size, "a piece of one cut later")
        assertNull(blendSidesOf(FaceName("F4.F3[F2.side1|F2.side2]")), "a shell's face offset from a round is the shell's")
        assertNull(blendSidesOf(FaceName("F2.top~[F4.F2.side0,F4.F2.side1]")))
    }

    private companion object {
        const val END_WALL = "side0"
        val SIDE_WALLS = listOf("side1", "side2", "side3")
    }
}
