package dittocad.ui

import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceRotation
import dittocad.model.document.rotationsHeld
import dittocad.viewport.Annotation
import dittocad.viewport.FaceKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A distance drawn between two picked faces is a size to type a value into: the face picked last moves along its
 * normal by what that takes, through the number that drives it, as a drag of its own handle would.
 */
class RelationEditsTest {
    private val sample = Session(SampleModel.document().unlocking("thickness", "hole"), SampleModel.TITLE)

    // The plate is 70 by 40 from the origin and as thick as its parameter, 20.
    private fun flat(normal: Vec3): FaceKey = sample.view.shown.faces.first { key ->
        key.body == "F1" && key.face.surface is Plane && key.face.normalAt(key.face.edges.first().midpoint).distanceTo(normal) < 1e-9
    }

    private fun level(normal: Vec3, axis: (Vec3) -> Double): Double = axis(flat(normal).face.edges.first().midpoint)

    private fun typed(label: String, value: String) {
        val (_, set) = assertNotNull(
            relationSizes(sample).firstOrNull {
                it.first.label == label
            },
            "$label is a size to edit: ${relationSizes(sample)}",
        )
        set(value)
    }

    @Test
    fun theDistanceBetweenTheTopAndTheBottomSetsTheThickness() {
        sample.view.select(Selection.Faces(listOf(flat(Vec3.Z), flat(-Vec3.Z))))
        val (size, _) = relationSizes(sample).single()
        assertEquals(RelationKind.BETWEEN_PLANES.label, size.label)
        assertEquals("20 mm", size.expression, "it opens at what it measures")
        typed(RelationKind.BETWEEN_PLANES.label, "30 mm")
        assertEquals(30.0, level(Vec3.Z) { it.z } - level(-Vec3.Z) { it.z }, 1e-9)
        assertTrue(sample.part.features.none { it.definition is FaceMoveFeature }, "the thickness, not a face move")
    }

    @Test
    fun theDistanceBetweenTheFrontAndTheBackSetsTheRectangle() {
        sample.view.select(Selection.Faces(listOf(flat(-Vec3.Y), flat(Vec3.Y))))
        typed(RelationKind.BETWEEN_PLANES.label, "50 mm")
        assertEquals(50.0, level(Vec3.Y) { it.y } - level(-Vec3.Y) { it.y }, 1e-9)
        assertTrue(sample.part.features.none { it.definition is FaceMoveFeature }, "the plate's own size, not a face move")
    }

    @Test
    fun theAngleBetweenTheFrontAndTheTopTurnsTheTopAboutTheirEdge() {
        val faces = { Selection.Faces(listOf(flat(-Vec3.Y), sample.view.shown.faces.first { it.face.name == top.face.name })) }
        sample.view.select(faces())
        assertEquals("90 deg", relationSizes(sample).single { it.first.label == RelationKind.ANGLE.label }.first.expression)
        typed(RelationKind.ANGLE.label, "100 deg")
        sample.view.select(faces())
        assertEquals("100 deg", relationSizes(sample).single { it.first.label == RelationKind.ANGLE.label }.first.expression)
        typed(RelationKind.ANGLE.label, "80 deg")
        sample.view.select(faces())
        assertEquals("80 deg", relationSizes(sample).single { it.first.label == RelationKind.ANGLE.label }.first.expression)
        val turns = sample.part.features.flatMap { it.rotationsHeld }
        assertEquals(1, turns.size, "one rotation of the top, edited again: $turns")
    }

    @Test
    fun theAngleBetweenTwoFacesIsDrawnOnceAsTheSizeToTypeWithItsDegreeSign() {
        sample.view.select(Selection.Faces(listOf(flat(-Vec3.Y), sample.view.shown.faces.first { it.face.name == top.face.name })))
        val driven = relationSizes(sample).map { it.first }
        val angle = driven.single { it.label == RelationKind.ANGLE.label }
        assertTrue(annotationsOf(sample, driven).none { it is Annotation.Angle }, "drawn once, as the size to type, not again beside it")
        assertEquals("90°", angle.annotation.text)
        val value = assertNotNull(dittocad.model.evaluation.evaluateExpression(angle.expression, emptyMap()).valueOrNull())
        assertEquals("90°", sizeLabel(angle.expression, value), "90 deg as typed reads 90°, not 90 deg = 90°")
        assertEquals(Math.PI / 2, assertNotNull(dittocad.model.evaluation.evaluateExpression("90°", emptyMap()).valueOrNull()).value, 1e-12)
    }

    private val top by lazy { flat(Vec3.Z) }
}
