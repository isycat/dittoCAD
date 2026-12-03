package dittocad.ui

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SetbackPatch
import dittocad.kernel.math.Vec3
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A fillet of a loop picked whole, as a double click picks it, keeps the loop as a chain (report 642): a corner round
 * dragged above it then adds the edge it makes to the loop, as picking the loop after the round would have. Edges that
 * are not a whole chain are kept as picked.
 */
class BlendChainPickTest {
    private fun box() = Part().adding("box", ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "40 mm"), "20 mm")).first

    private fun Session.topLoop(): List<Pickables.Drawn> {
        val pickables = Pickables(view.shown)
        val top = view.shown.faces.first { key -> key.face.surface is Plane && key.face.edges.all { it.midpoint.z > HALF_HEIGHT } }
        val start = pickables.edges.first { it.key.edge === top.face.edges.first() }
        val chain = edgeChain(start, pickables.edges, top, facing = Vec3.Z)
        return pickables.edges.filter { it.key in chain }
    }

    @Test
    fun aLoopPickedWholeIsKeptAsAChainAndPartOfOneAsEdges() {
        val session = Session(box(), "box")
        val loop = session.topLoop()
        assertEquals(4, loop.size)
        session.blend(Blended(loop.map { it.key }), BlendShape.FILLET)
        val whole = session.part.features.last().definition as BlendFeature
        assertEquals(1, whole.chains.size, "$whole")
        assertTrue(whole.edges.isEmpty(), "$whole")
        assertEquals(FaceReference("F1.top"), whole.chains.single().along)
        assertEquals(4, whole.chains.single().edges.size)

        val part = Session(box(), "box")
        part.blend(Blended(part.topLoop().drop(1).map { it.key }), BlendShape.FILLET)
        val some = part.part.features.last().definition as BlendFeature
        assertTrue(some.chains.isEmpty(), "$some")
        assertEquals(3, some.edges.size)
    }

    @Test
    fun aCornerRoundPutAboveALoopFilletMeetsItInASetBackCorner() {
        val session = Session(box(), "box")
        session.blend(Blended(session.topLoop().map { it.key }), BlendShape.FILLET)
        val loop = session.part.features.last().id
        val upright = EdgeReference(FaceReference("F1.side0"), FaceReference("F1.side1"))
        session.change(session.part.adding("corner", BlendFeature(listOf(upright), "5 mm"), priority = -1).first)
        assertTrue(session.evaluation.problems.isEmpty(), "${session.evaluation.problems}")
        val body = session.evaluation.solids.values.single()
        // The loop, picked on the sharp corner, is built on no face of the round: they meet in one set-back corner.
        val rounds = body.faces.filter { it.name.value.startsWith("${loop.value}[") }
        assertEquals(4, rounds.count { it.surface is Cylinder }, rounds.map { it.name.value }.toString())
        assertEquals(1, body.faces.count { it.surface is SetbackPatch }, "the loop and the round meet in one set-back corner")
    }

    private companion object {
        const val HALF_HEIGHT = 10.0
    }
}
