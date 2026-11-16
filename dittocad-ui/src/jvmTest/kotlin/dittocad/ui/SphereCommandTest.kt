package dittocad.ui

import dittocad.kernel.check.MassProperties
import dittocad.model.document.BodyId
import dittocad.model.document.Part
import dittocad.model.document.SphereFeature
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Add sphere (owner report 432): a ball at the origin, its radius open to type, then edited by its radius. */
class SphereCommandTest {
    private val session = Session(Part(), "ball")
    private val workspace = Workspace(session)

    @Test
    fun addSphereMakesABallWithItsRadiusOpenToType() {
        assertTrue(workspace.runCommand(Commands.ADD_SPHERE))
        val made = session.part.features.single()
        assertIs<SphereFeature>(made.definition)
        assertEquals(Opening(made.id, SizeField.RADIUS), session.view.opening, "its radius open to type")
        session.update(made.id) { it.copy(definition = (it.definition as SphereFeature).copy(radius = "5 mm")) }
        val volume = MassProperties.of(session.evaluation.bodies.getValue(BodyId.of(made.id))).volume
        assertTrue(kotlin.math.abs(volume - 4.0 / 3 * PI * 125) < 1e-4, "a ball of radius 5, not $volume")
    }
}
