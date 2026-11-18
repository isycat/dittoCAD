package dittocad.ui

import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RotationAxis
import dittocad.viewport.FaceKey
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Move on one face picked opens the move tool on the face (Model: attributes): its arrows carry the face, its location,
 * and its rings rotate it about the pivot, its rotation; each an attribute of what made the face, never an element.
 */
class FaceMoveToolTest {
    // A 40 x 30 block from the origin, 20 tall.
    private val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first

    private fun Session.flat(normal: Vec3): FaceKey = view.shown.faces.first { key ->
        key.face.surface is Plane && key.face.normalAt(key.face.edges.first().midpoint).distanceTo(normal) < 1e-9
    }

    private fun Session.volume() = MassProperties.of(evaluation.bodies.values.single()).volume

    @Test
    fun theTopMovedUpByItsArrowIsTheBlocksTopLocation() {
        val session = Session(block, "block")
        session.view.select(Selection.Faces(listOf(session.flat(Vec3.Z))))
        assertTrue(Workspace(session).runCommand(MoveCommands.MOVE))
        assertIs<Mover.Face>(assertNotNull(session.view.tool, "the move tool open").movers.single())
        assertTrue(session.dragMoveArrow(Vec3.Z, 5.0))
        session.applyMove()
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(40.0 * 30.0 * 25.0, session.volume(), 1e-6, "the top 5 up")
        val maker = session.part.features.single()
        assertEquals(listOf("0 mm", "0 mm", "5 mm"), maker.faceLocations.single().location, "the top's location, held by the block")
    }

    @Test
    fun theTopRotatedByARingIsTheBlocksTopRotation() {
        val session = Session(block, "block")
        session.view.select(Selection.Faces(listOf(session.flat(Vec3.Z))))
        assertTrue(Workspace(session).runCommand(MoveCommands.MOVE))
        session.cycleMoveHandle()
        assertEquals(ToolHandle.ROTATE, session.view.tool?.handle)
        assertTrue(session.turnMoveRing(Vec3.X, 10.0))
        session.applyMove()
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(1, session.part.features.size, "no element added")
        assertIs<RotationAxis.Fixed>(session.part.features.single().faceRotations.single().about)
        val top = session.view.shown.faces.single { it.face.name.value.endsWith("top") }.face.surface as Plane
        assertEquals(kotlin.math.cos(Math.toRadians(10.0)), abs(top.frame.z dot Vec3.Z), 1e-9, "tilted 10 degrees")
    }

    @Test
    fun aHolesWallMovedAcrossCarriesTheHole() {
        val plate = block.adding(
            "hole",
            ExtrudeFeature(
                ProfileDefinition.Circle("4 mm"),
                "-30 mm",
                origin = listOf("20 mm", "15 mm", "25 mm"),
                operation = Operation.Cut(),
            ),
        ).first
        val session = Session(plate, "plate")
        val wall = session.view.shown.faces.single { it.face.surface is Cylinder }
        session.view.select(Selection.Faces(listOf(wall)))
        assertTrue(Workspace(session).runCommand(MoveCommands.MOVE))
        assertTrue(session.dragMoveArrow(Vec3.X, 6.0))
        session.applyMove()
        assertEquals(emptyList(), session.evaluation.problems)
        val axis = (session.view.shown.faces.single { it.face.surface is Cylinder }.face.surface as Cylinder).frame.origin
        assertEquals(26.0, axis.x, 1e-6, "the hole carried 6 along X")
        assertTrue(session.part.features.none { it.definition is FaceMoveFeature }, "held by the hole itself")
    }
}
