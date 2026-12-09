package dittocad.ui

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Joint
import dittocad.model.document.JointKind
import dittocad.model.document.Part
import dittocad.model.document.PartFace
import dittocad.model.document.PartId
import dittocad.model.document.PartPlace
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.addingAssembly
import dittocad.model.evaluation.instancingPart
import dittocad.model.evaluation.movingPart
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Delete on what links tie together: a linked part, the part others link to, a part a joint holds, an assembly holding
 * a linked part, one holding a part linked to from outside it, and every assembly together. Each is taken away, what
 * builds on it too where asked, with nothing failing and no problem left; one undo brings the document back as it was.
 */
class DeleteLinkedTest {
    private fun block(n: Int) = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm")).first
        .copy(id = PartId("P$n"), name = "Part $n")

    /**
     * Four blocks, the third and fourth joined; an instance of the first; the instance in one assembly and the first in
     * another, so each assembly holds one end of the link.
     */
    private fun document(): Document {
        val parts = (1..BLOCKS).map(::block)
        val places = parts.mapIndexed { i, part -> PartPlace(part.id, listOf(i * APART, 0.0, 0.0)) }
        val joint =
            Joint(
                "Joint",
                PartFace(PartId("P3"), FaceReference("F1.top")),
                PartFace(PartId("P4"), FaceReference("F1.bottom")),
                JointKind.MATE,
            )
        val (linked, instance) = Document(parts = parts, nextPart = BLOCKS + 1, places = places, joints = listOf(joint))
            .instancingPart(SOURCE, "Instance", Transform.translation(Vec3(0.0, APART, 0.0)))
        val (withA, holdingLinked) = linked.addingAssembly("Holding the instance")
        val (withB, holdingSource) = withA.addingAssembly("Holding the source")
        return withB.movingPart(instance, holdingLinked).movingPart(SOURCE, holdingSource)
    }

    /** Each case, named, with what is picked for it. */
    private fun cases(document: Document): List<Pair<String, Selection>> {
        val instance = document.parts.single { it.link != null }.id
        val (holdingLinked, holdingSource) = document.assemblies.map { it.id }
        return listOf(
            "the linked part" to Selection.Part(instance),
            "the part others link to" to Selection.Part(SOURCE),
            "the part a joint holds" to Selection.Part(PartId("P3")),
            "the assembly holding linked parts" to Selection.Assembly(holdingLinked),
            "the assembly holding a part linked to from elsewhere" to Selection.Assembly(holdingSource),
            "every assembly together" to Selection.Rows(document.assemblies.map { Selection.Assembly(it.id) }),
        )
    }

    @Test
    fun whatLinksTieTogetherIsDeletedAndOneUndoBringsItBack() {
        val start = document()
        val failed = cases(start).mapNotNull { (what, picked) ->
            val session = Session(start, "linked")
            val workspace = Workspace(session)
            session.view.enterPart(null)
            session.view.select(picked)
            assertTrue(workspace.runCommand(Commands.DELETE), "Delete runs on $what")
            session.question()?.answers?.firstOrNull { it.default }?.give()
            val problems = buildList {
                if (session.document == start) add("nothing was deleted")
                workspace.notices.of(workspace.shown)?.takeIf { it.failed }?.let { add("failed: ${it.text}") }
                session.evaluation.problems.takeIf { it.isNotEmpty() }?.let { add("problems: ${it.map { p -> p.said }}") }
            }
            session.undo()
            "$what: ${problems + listOfNotNull("undo did not bring it back whole".takeIf { session.document != start })}"
                .takeIf { problems.isNotEmpty() || session.document != start }
        }
        assertEquals(emptyList(), failed)
    }

    @Test
    fun theCasesAreAllThere() {
        val document = document()
        assertNotEquals(null, document.parts.singleOrNull { it.link != null }, "one linked part")
        assertEquals(2, document.assemblies.size, "two assemblies")
        assertNull(document.parts.single { it.id == SOURCE }.link, "the source links to nothing")
    }

    private companion object {
        val SOURCE = PartId("P1")
        const val BLOCKS = 4
        const val APART = 40.0
    }
}
