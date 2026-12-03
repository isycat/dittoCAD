package dittocad.ui

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.exchange.step.numbers
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.MovedCopies
import dittocad.model.document.FaceReference
import dittocad.model.document.ImportedFeature
import dittocad.model.document.PartId
import dittocad.model.evaluation.LaidOut
import dittocad.model.evaluation.RawPlacing
import dittocad.model.evaluation.middleOf
import dittocad.model.evaluation.solidRead
import dittocad.model.exchange.StepDocuments
import dittocad.viewport.InPart
import dittocad.viewport.Ray
import dittocad.viewport.inPart
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Parts that each place a file's solid, turned and moved, show the solid where it stands carried by its motion: opening
 * them, drawing them, picking on them, opening each part and looking at the whole again, and dragging one lay out no
 * volume and copy no body. What a pick answers is where the solid is drawn, and what it writes into the part is in the
 * part's own frame.
 */
@OptIn(InPart::class, RawPlacing::class)
class PlacedVolumesStandTest {
    private val step = StepExport.write(
        "block",
        listOf(StepSolid("block", Solids.box(Vec3(10.0, 4.0, 2.0), "block", Frame.WORLD).orThrow())),
        "",
    )

    private val placings = (0 until PARTS).map { i ->
        Transform.translation(Vec3(30.0 * i, 1.0, -0.5)) after Transform.rotation(Vec3(1.0, 2.0, 3.0).normalized(), 0.3 * (i + 1))
    }

    private val document = run {
        val read = StepDocuments.read(step, "block.step", asDocument = false).document
        val part = read.parts.single()
        read.copy(
            parts = placings.mapIndexed { i, by ->
                part.copy(
                    id = PartId("P${i + 1}"),
                    name = "block ${i + 1}",
                    features = part.features.map { feature ->
                        (feature.definition as? ImportedFeature)?.let { feature.copy(definition = it.copy(placing = by.numbers())) }
                            ?: feature
                    },
                )
            },
        )
    }

    private fun laidOut() = LaidOut.count to MovedCopies.bodies

    @Test
    fun placedSolidsAreShownPickedSwitchedAndDraggedWithNoneLaidOut() {
        val before = laidOut()
        val session = Session(document, "placed").also { it.view.enterPart(null) }
        val drawn = session.view.drawing.scene.bodies.filter { !colliding(it.id) }
        assertEquals(PARTS, drawn.size, "every part drawn")
        assertTrue(drawn.all { it.own != null }, "each solid drawn where it stands, carried into its part")
        assertEquals(1, drawn.map { it.body.solidRead() }.distinct().size, "every part's solid the file's one solid")
        assertEquals(before, laidOut(), "volumes laid out, bodies copied, opening and drawing")

        val shown = session.view.shown
        val pickables = Pickables(shown)
        runBlocking { pickables.warm() }
        shown.bodies.forEach { body ->
            shown.facesOf(body.id).forEach { face ->
                val own = assertNotNull(body.own)
                val middle = session.drawnMiddle(face)
                // The key answers where the part is drawn, and writes back where the part's own frame has it.
                assertTrue(face.signedDistance(middle) in -NEAR..NEAR, "${face.name} drawn through its key")
                val standing = own.inverse().point(face.inPart(middle))
                assertTrue(face.face.surface.signedDistance(standing) in -NEAR..NEAR, "${face.name} in its part's frame")
            }
        }
        assertEquals(before, laidOut(), "volumes laid out, bodies copied, picking")

        session.document.parts.forEach { part ->
            session.view.enterPart(part.id)
            assertTrue(session.view.drawing.scene.bodies.isNotEmpty(), "${part.name} drawn opened")
            session.view.enterPart(null)
            session.view.drawing
        }
        assertEquals(before, laidOut(), "volumes laid out, bodies copied, opening each part and leaving it")

        val part = PartId("P1")
        val face = session.view.shown.faces.first { session.view.drawing.partOf(it.body) == part }
        session.view.select(Selection.Part(part))
        val from = session.drawnMiddle(face) + Vec3(0.0, 0.0, ABOVE)
        val drag = assertNotNull(session.partDragAt(Pick.OnFace(face), Ray(from, -Vec3.Z), Vec3.Z))
        repeat(STEPS) { k -> session.dragPart(drag, Ray(from + Vec3(0.0, -1.0 - k, 0.0), -Vec3.Z)) }
        session.view.drawing
        assertEquals(before, laidOut(), "volumes laid out, bodies copied, dragging a part")
    }

    /**
     * Inside a placed part, the move tool's reads of a face (which face, its origin) and what a pattern of the part's
     * volume repeats read the solid where it stands: nothing laid out, and the origin where the face is drawn.
     */
    @Test
    fun theMoveToolAndRepeatsReadAPlacedSolidWhereItStands() {
        val session = Session(document, "placed").also { it.view.enterPart(PartId("P1")) }
        val (id, volume) = session.evaluation.bodies.entries.single()
        val own = assertNotNull(volume.own)
        val face = volume.solid.faces.first()
        val mover = Mover.Face(FaceReference(face.name.value), id)
        val before = laidOut()
        assertEquals(id, session.faceOf(mover)?.first, "the face found on its volume")
        val origin = session.faceOriginOf(mover)
        assertTrue(origin.distanceTo(own.point(middleOf(face))) < NEAR, "the face's origin where it is drawn")
        val repeated = session.volumesOf(Repeated(id.creator))
        assertEquals(listOf(volume), repeated, "a pattern repeats the volume as it is placed")
        assertEquals(before, laidOut(), "volumes laid out, bodies copied, reading a face and a repeat inside a placed part")
    }

    private companion object {
        const val PARTS = 3
        const val STEPS = 4
        const val ABOVE = 50.0
        const val NEAR = 1e-9
    }
}
