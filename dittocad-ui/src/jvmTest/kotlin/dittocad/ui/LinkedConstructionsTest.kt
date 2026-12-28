package dittocad.ui

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.snapLinksOf
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.makerOf
import dittocad.viewport.EdgeKey
import dittocad.viewport.VertexKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A construction made from picked model geometry, a point at a round face's centre, a corner or where three faces
 * meet, a line where two faces meet, a plane through two edges or of a circle, is linked to it by the one link every
 * construction uses: it follows it as edits move it, and is listed after what made it, never before (2026-11-20).
 */
class LinkedConstructionsTest {
    private fun session(): Session {
        val part = Part()
            .adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
            .adding(
                "boss",
                ExtrudeFeature(
                    ProfileDefinition.Circle("6 mm"),
                    "10 mm",
                    origin = listOf("20 mm", "15 mm", "20 mm"),
                    operation = Operation.Add(),
                ),
            ).first
            .adding(
                "other",
                ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "5 mm", origin = listOf("80 mm", "0 mm", "0 mm")),
            )
            .first
        return Session(Document.of(part), "points")
    }

    private fun Session.names() = listed(null).mapNotNull { row -> (row as? Selection.Feature)?.let { part.feature(it.id).name } }

    private fun Session.pointAt(id: FeatureId): Vec3 = assertIs<DatumGeometry.Point>(evaluation.datums[id], "${evaluation.outcomes[id]}").at

    private fun Session.made(): Pair<FeatureId, Datum> = part.features.last().let { it.id to (it.definition as ConstructionFeature).datum }

    /** [feature], made as [datum], is plain construction tied to what was picked by links, not placed by numbers. */
    private fun Session.assertTied(feature: FeatureId, datum: Datum) {
        assertTrue(datum is Datum.Plane || datum is Datum.Line || datum is Datum.Point, "plain construction: $datum")
        assertTrue(document.snapLinksOf(active, HandleOwner.Feature(feature)).isNotEmpty(), "tied to what was picked")
    }

    @Test
    fun aCylinderAxisFollowsItsFaceUntilOnlyItsLocationIsUnlinked() {
        val session = session()
        val boss = session.part.features.single { it.name == "boss" }.id
        session.view.select(session.scene.faces.first { makerOf(it) == boss && it.face.surface is Cylinder })
        assertTrue(Workspace(session).runCommand(Commands.LINE_FROM_CYLINDER))
        val (line, datum) = session.made()
        assertIs<Datum.Line>(datum)
        fun links() = session.document.snapLinksOf(session.active, HandleOwner.Feature(line))
        fun axis() = assertIs<DatumGeometry.Line>(session.evaluation.datums[line])
        fun move(x: String) = session.update(boss) {
            it.copy(definition = (it.definition as ExtrudeFeature).copy(origin = listOf(x, "15 mm", "20 mm")))
        }
        move("25 mm")
        assertEquals(25.0, axis().origin.x, 1e-6)
        session.unlinkSnap(links().single { it.handle.names == HandleNames.LOCATION })
        move("20 mm")
        assertEquals(25.0, axis().origin.x, 1e-6)
        assertEquals(listOf(HandleNames.FACING), links().single().handle.names)
        assertTrue(links().single() in session.evaluation.links.held)
    }

    @Test
    fun aPointAtARoundFacesCentreFollowsItAndStandsAfterIt() {
        val session = session()
        val boss = session.part.features.single { it.name == "boss" }.id
        val side = session.scene.faces.first { makerOf(it) == boss && it.face.surface is Cylinder }
        session.view.select(side)
        assertTrue(Workspace(session).runCommand(Commands.POINT_AT_CENTRE))
        val (point, datum) = session.made()
        session.assertTied(point, datum)
        assertEquals(0.0, session.pointAt(point).distanceTo(Vec3(20.0, 15.0, 25.0)), 1e-6)
        val names = session.names()
        val name = session.part.feature(point).name
        assertTrue(names.indexOf(name) > names.indexOf("boss"), "after the boss it is the centre of: $names")
        session.update(boss) { it.copy(definition = (it.definition as ExtrudeFeature).copy(origin = listOf("25 mm", "15 mm", "20 mm"))) }
        assertEquals(25.0, session.pointAt(point).x, 1e-6, "it follows the boss")
    }

    @Test
    fun aPointAtACornerFollowsItAndStandsAfterIt() {
        val session = session()
        val block = session.evaluation.solids.values.first { body -> body.faces.any { it.name.value.startsWith("F1.") } }
        val corner = block.vertices.first { it.position.distanceTo(Vec3(40.0, 30.0, 0.0)) < 1e-9 }
        session.view.select(Selection.Vertices(listOf(VertexKey("F1", corner, emptySet()))))
        assertTrue(Workspace(session).runCommand(Commands.POINT_AT_CORNER))
        val (point, datum) = session.made()
        session.assertTied(point, datum)
        val names = session.names()
        assertTrue(names.indexOf(session.part.feature(point).name) > names.indexOf("block"), "after the block: $names")
        session.update(FeatureId("F1")) {
            it.copy(definition = (it.definition as ExtrudeFeature).copy(profile = ProfileDefinition.Rectangle("50 mm", "30 mm")))
        }
        assertEquals(50.0, session.pointAt(point).x, 1e-6, "it follows the corner")
    }

    // The block's flat face square to [axis] at [at] along it.
    private fun Session.blockFace(axis: Vec3, at: Double) = scene.faces.first { key ->
        val frame = (key.face.surface as? Plane)?.frame
        makerOf(key) == FeatureId("F1") && frame != null && kotlin.math.abs(kotlin.math.abs(frame.z dot axis) - 1) < 1e-9 &&
            kotlin.math.abs((frame.origin dot axis) - at) < 1e-9
    }

    private fun Session.widen() = update(FeatureId("F1")) {
        it.copy(definition = (it.definition as ExtrudeFeature).copy(profile = ProfileDefinition.Rectangle("50 mm", "30 mm")))
    }

    private fun Session.after(feature: FeatureId, maker: String) {
        val names = names()
        assertTrue(names.indexOf(part.feature(feature).name) > names.indexOf(maker), "after $maker: $names")
    }

    @Test
    fun aPointWhereThreeFacesMeetFollowsThem() {
        val session = session()
        session.view.select(
            Selection.Faces(
                listOf(Vec3(1.0, 0.0, 0.0) to 40.0, Vec3(0.0, 1.0, 0.0) to 30.0, Vec3(0.0, 0.0, 1.0) to 0.0).map { (axis, at) ->
                    session.blockFace(axis, at)
                },
            ),
        )
        assertTrue(Workspace(session).runCommand(HoldTools.POINT_WHERE_PLANES_MEET))
        val (point, datum) = session.made()
        session.assertTied(point, datum)
        session.after(point, "block")
        session.widen()
        assertEquals(0.0, session.pointAt(point).distanceTo(Vec3(50.0, 30.0, 0.0)), 1e-6, "it follows the corner")
    }

    @Test
    fun aLineWhereTwoFacesMeetFollowsTheirEdge() {
        val session = session()
        session.view.select(
            Selection.Faces(
                listOf(Vec3(1.0, 0.0, 0.0) to 40.0, Vec3(0.0, 1.0, 0.0) to 30.0).map { (axis, at) ->
                    session.blockFace(axis, at)
                },
            ),
        )
        assertTrue(Workspace(session).runCommand(Commands.LINE_WHERE_PLANES_MEET))
        val (line, datum) = session.made()
        session.assertTied(line, datum)
        session.after(line, "block")
        session.widen()
        val at = assertIs<DatumGeometry.Line>(session.evaluation.datums[line]).origin
        assertEquals(50.0, at.x, 1e-6, "it follows the edge")
    }

    @Test
    fun aPlaneThroughTwoEdgesFollowsThem() {
        val session = session()
        // The foot and the top of the side facing x: a wider block moves the plane, facing as it did.
        session.view.select(
            Selection.Edges(
                session.blockFace(Vec3(1.0, 0.0, 0.0), 40.0).face.edges.filter { edge ->
                    edge.curve is Line && edge.startVertex.position.z == edge.endVertex.position.z
                }.map { EdgeKey("F1", it, emptySet()) },
            ),
        )
        assertTrue(Workspace(session).runCommand(HoldTools.PLANE_THROUGH_LINES))
        val (plane, datum) = session.made()
        session.assertTied(plane, datum)
        session.after(plane, "block")
        val before = assertIs<DatumGeometry.Plane>(session.evaluation.datums[plane]).frame
        session.widen()
        val now = assertIs<DatumGeometry.Plane>(session.evaluation.datums[plane]).frame
        assertEquals(50.0, now.origin.x, 1e-6, "it follows the side")
        assertEquals(0.0, (now.z - before.z).length, 1e-6, "facing as it did")
    }

    @Test
    fun aPlaneOfACircleFollowsItAndFacesAsItDoes() {
        val session = session()
        val boss = session.part.features.single { it.name == "boss" }.id
        val rim = session.scene.faces.first { makerOf(it) == boss && it.face.surface is Cylinder }.face.edges
            .first { edge -> (edge.curve as? Circle)?.frame?.origin?.z?.let { it > 25.0 } == true }
        session.view.select(Selection.Edges(listOf(EdgeKey(session.scene.faces.first { makerOf(it) == boss }.body, rim, emptySet()))))
        assertTrue(Workspace(session).runCommand(HoldTools.PLANE_OF_CIRCLE))
        val (plane, datum) = session.made()
        session.assertTied(plane, datum)
        session.after(plane, "boss")
        val frame = { assertIs<DatumGeometry.Plane>(session.evaluation.datums[plane]).frame }
        assertEquals(1.0, frame().z dot (rim.curve as Circle).frame.z, 1e-6, "facing as the circle does")
        session.update(boss) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "15 mm")) }
        assertEquals(35.0, frame().origin.z, 1e-6, "it follows the boss's top")
    }
}
