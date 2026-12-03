package dittocad.ui

import dittocad.kernel.geometry.Plane
import dittocad.kernel.mesh.meshPointsPut
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * While a cut is dragged it is applied after the later cuts that lie clear of it, so a step of the drag computes that
 * cut alone, and a flat face is meshed round the hole dragged alone, into the mesh opening the document makes; once the drag is over, or the tool it was made in
 * is applied or cancelled, the document is evaluated with every cut in its place and meshed as from nothing, and what is
 * shown is what opening the document shows.
 */
class DragSettlesTest {
    private fun hole(x: Double, y: Double) = ExtrudeFeature(
        ProfileDefinition.Circle("3 mm"),
        "30 mm",
        operation = Operation.Cut(),
        origin = listOf("$x mm", "$y mm", "-10 mm"),
    )

    /** A plate with [HOLES] round holes in a row, each a cut of its own: the plate is F1, hole k is F(k + 1). */
    private val plate: Part = (1..HOLES).fold(
        Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("${PITCH * (HOLES + 1)} mm", "40 mm"), "10 mm")).first,
    ) { part, k -> part.adding("hole $k", hole(PITCH * k, MIDDLE)).first }

    private val first = FeatureId("F2")

    private fun faces(evaluation: Evaluation) = evaluation.solids.mapValues { (_, body) -> body.faces.map { it.name.value } }

    private fun Session.shown() = resultOf(active).evaluation

    private fun Session.meshes() = resultOf(active).meshes.byBody.values.map { it.first }

    /** Each face's points and triangles, volume by volume. */
    private fun Session.triangles() = meshes().map { mesh -> mesh.faces.map { Triple(it.face.name, it.positions, it.triangles.toList()) } }

    /** The meshes of the plate's flat faces, point for point. */
    private fun Session.flat() = meshes().map { mesh ->
        mesh.faces.filter { it.face.surface is Plane }.map { Triple(it.face.name, it.positions, it.triangles.toList()) }
    }

    private fun <T> counted(work: () -> T): Pair<T, Long> = meshPointsPut().let { before -> work() to meshPointsPut() - before }

    private fun Session.dragFirstHole() = (1..STEPS).forEach { step -> update(first) { it.copy(definition = hole(PITCH, MIDDLE + step)) } }

    @Test
    fun aDragOverEveryCutIsInItsPlaceAsOpeningTheDocumentShowsIt() {
        val session = Session(plate, "plate")
        val before = faces(session.shown())
        session.beginGesture()
        session.dragFirstHole()
        assertFalse(session.shown().inOrder, "the hole dragged applied after the rest while the drag goes on")
        session.endGesture()
        assertTrue(session.shown().inOrder, "every cut in its place once the drag is over")
        assertEquals(faces(Evaluator().evaluate(session.part)), faces(session.shown()), "as a fresh evaluation makes it")
        assertEquals(faces(Session(session.part, "plate").shown()), faces(session.shown()), "as opening the document shows it")
        session.undo()
        assertTrue(session.shown().inOrder)
        assertEquals(before, faces(session.shown()), "and undone, as it was")
    }

    @Test
    fun aDragOverTheMeshIsAsOpeningTheDocumentMakesIt() {
        listOf(1, HOLES).forEach { k ->
            val session = Session(plate, "plate")
            session.beginGesture()
            val step = { at: Int -> session.update(FeatureId("F${k + 1}")) { it.copy(definition = hole(PITCH * k, MIDDLE + at)) } }
            (1 until STEPS).forEach(step)
            val put = counted { step(STEPS) }.second
            val (opened, open) = counted { Session(session.part, "plate") }
            assertTrue(put * LESS < open, "a step round hole $k puts in $put points, opening the document $open")
            assertEquals(opened.flat(), session.flat(), "the plate's flat faces at the step are those opening the document makes")
            assertFalse(opened.meshes().any { it.passing })
            session.endGesture()
            assertFalse(session.meshes().any { it.passing }, "no patched mesh once the drag is over")
            assertEquals(Session(session.part, "plate").triangles(), session.triangles(), "meshed as opening the document meshes it")
        }
    }

    @Test
    fun aHolesRadiusDraggedIsMeshedAsOpeningTheDocumentMeshesIt() {
        val session = Session(plate, "plate")
        session.beginGesture()
        (1..STEPS).forEach { step ->
            session.update(first) {
                val hole = it.definition as ExtrudeFeature
                it.copy(definition = hole.copy(profile = ProfileDefinition.Circle("${3 + step * 0.37} mm")))
            }
        }
        session.endGesture()
        assertFalse(session.meshes().any { it.passing }, "no patched mesh once the drag is over")
        assertEquals(Session(session.part, "plate").triangles(), session.triangles(), "meshed as opening the document meshes it")
    }

    @Test
    fun aFaultMidDragDropsTheDragsMeshesAsLettingGoDoes() {
        val session = Session(plate, "plate")
        val workspace = Workspace(session)
        session.beginGesture()
        session.dragFirstHole()
        assertFalse(session.shown().inOrder, "the drag's evaluation is shown")
        workspace.caught(IndexOutOfBoundsException("Index 1 out of bounds for length 1"))
        assertFalse(session.meshes().any { it.passing }, "no patched mesh once a fault took the drag back")
        assertEquals(Session(session.part, "plate").triangles(), session.triangles(), "meshed as opening the document meshes it")
    }

    @Test
    fun aHoleDraggedAcrossAFacesEdgeIsPatchedCoveringTheFaceAsItIs() {
        // A hole near the plate's corner, dragged out across its edge into a notch and back, then its radius grown
        // across both edges and the next hole, step by step, as a radius handle drags it.
        val session = Session(plate, "plate")
        session.beginGesture()
        val moves = listOf(6.0, 3.0, 1.0, -1.0, 1.0, 4.0).map { y -> hole(PITCH, y) }
        val grows = listOf(5.0, 9.0, 14.0, 19.0, 22.0, 17.0).map { r -> hole(8.0, 6.0).copy(profile = ProfileDefinition.Circle("$r mm")) }
        var put = 0L
        var opened = 0L
        (moves + grows).forEachIndexed { step, made ->
            val y = step
            put += counted { session.update(first) { it.copy(definition = made) } }.second
            val (fresh, open) = counted { Session(session.part, "plate") }
            opened += open
            val areas = { mesh: List<dittocad.kernel.mesh.BodyMesh> ->
                mesh.flatMap { it.faces }.associate { face -> face.face.name to areaOf(face) }
            }
            val now = areas(session.meshes())
            areas(fresh.meshes()).forEach { (name, area) ->
                assertEquals(area, now[name] ?: 0.0, 1e-3 * maxOf(1.0, area), "$name at step $y: no triangle off the face")
            }
        }
        assertTrue(put * LESS < opened, "the drag's steps put in $put points, opening the document at each $opened")
        session.endGesture()
    }

    @Test
    fun aHolesRadiusGrownThroughABlockOnAPlateIsMeshedCoveringEachFaceAsItIsAtEveryStep() {
        // A block standing on a plate, a hole through both whose radius a drag grows past the block's sides to R 22.
        val block = ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "20 mm", origin = listOf("30 mm", "10 mm", "10 mm"))
        val through = { r: Double ->
            ExtrudeFeature(
                ProfileDefinition.Circle("$r mm"),
                "50 mm",
                operation = Operation.Cut(),
                origin = listOf("40 mm", "20 mm", "-10 mm"),
            )
        }
        val base = Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("100 mm", "40 mm"), "10 mm")).first
            .adding("block", block).first.adding("hole", through(3.0)).first
        val hole = FeatureId("F3")
        val session = Session(base, "blocks")
        session.beginGesture()
        listOf(5.0, 8.0, 10.5, 12.0, 14.5, 17.0, 20.0, 22.0).forEach { r ->
            session.update(hole) { it.copy(definition = through(r)) }
            val fresh = Session(session.part, "blocks").meshes().flatMap { it.faces }.associate { it.face.name to areaOf(it) }
            val now = session.meshes().flatMap { it.faces }.associate { it.face.name to areaOf(it) }
            fresh.forEach { (name, area) ->
                assertEquals(area, now[name] ?: 0.0, 1e-3 * maxOf(1.0, area), "$name at R $r: no triangle off the face")
            }
        }
        session.endGesture()
    }

    private fun areaOf(mesh: dittocad.kernel.mesh.FaceMesh): Double = (mesh.triangles.indices step 3).sumOf { i ->
        val (a, b, c) = listOf(i, i + 1, i + 2).map { mesh.positions[mesh.triangles[it]] }
        ((b - a) cross (c - a)).length / 2
    }

    @Test
    fun aToolAppliedOrCancelledLeavesEveryCutInItsPlace() {
        val session = Session(plate, "plate")
        val before = faces(session.shown())
        session.toolEdit.open()
        session.dragFirstHole()
        assertFalse(session.shown().inOrder, "the hole changed applied after the rest while the tool is open")
        session.toolEdit.apply()
        assertTrue(session.shown().inOrder, "every cut in its place once the tool is applied")
        assertEquals(faces(Evaluator().evaluate(session.part)), faces(session.shown()), "as a fresh evaluation makes it")
        session.toolEdit.open()
        session.update(first) { it.copy(definition = hole(PITCH, MIDDLE)) }
        session.toolEdit.cancel()
        assertTrue(session.shown().inOrder, "every cut in its place once the tool is cancelled")
        assertEquals(faces(Evaluator().evaluate(session.part)), faces(session.shown()), "as a fresh evaluation makes it")
        session.undo()
        assertEquals(before, faces(session.shown()), "and undone, as it was")
    }

    private companion object {
        const val HOLES = 6
        const val PITCH = 20.0
        const val MIDDLE = 20.0
        const val STEPS = 3

        /** How many times fewer points a step of a drag puts in than opening the document does, at the least. */
        const val LESS = 2
    }
}
