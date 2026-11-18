package dittocad.model

import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceRotation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RotationAxis
import dittocad.model.evaluation.Evaluator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Report 653. A face
 * turned about a line, inside an element, goes where the element goes: the volume moved is the volume as it was, moved.
 */
class FaceTurnsFollowTheirElementTest {
    private fun part(at: List<String>): Part {
        val (start, element) = Part().addingElement("element 1")
        val (made, block) = start.adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm"), element = element)
        // The top tilted 10 degrees about the line along X through (0, 10, 10), as dragging its ring writes it.
        val tilt = FaceRotation(FaceReference("$block.top"), RotationAxis.Fixed(listOf(0.0, 10.0, 10.0), listOf(1.0, 0.0, 0.0)), "10 deg")
        return made.updating(block) { it.copy(faceRotations = listOf(tilt)) }
            .let { moved -> moved.copy(elements = moved.elements.map { it.copy(location = at) }) }
    }

    @Test
    fun aTurnedFaceMovesWithItsElement() {
        val here = Evaluator().evaluate(part(listOf("0 mm", "0 mm", "0 mm")))
        val there = Evaluator().evaluate(part(listOf("50 mm", "30 mm", "5 mm")))
        assertTrue(here.problems.isEmpty() && there.problems.isEmpty(), "${here.problems} ${there.problems}")
        val (was, now) = here.bodies.values.single() to there.bodies.values.single()
        assertEquals(MassProperties.of(was).volume, MassProperties.of(now).volume, 1e-6, "the same shape")
        val step = Vec3(50.0, 30.0, 5.0)
        assertTrue((now.bounds.min - (was.bounds.min + step)).length < 1e-6, "${was.bounds} moved to ${now.bounds}")
        assertTrue((now.bounds.max - (was.bounds.max + step)).length < 1e-6, "${was.bounds} moved to ${now.bounds}")
    }
}
