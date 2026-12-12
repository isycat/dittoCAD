package dittocad.kernel

import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.lost
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.numbers.Message
import dittocad.numbers.Notation
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The curve where two surfaces cross, lost by steps that ran off to a point that is no number, is a refusal that says
 * so: no angle, distance or place of it is a number to write. Its message was written with the angle at that point,
 * which is none, and writing it stopped on a fault of its own (an E-Ring of the RC buggy dragged).
 */
class LostAtNoNumberTest {
    @Test
    fun aCurveLostAtNoNumberIsARefusalThatCanBeRead() {
        val meeting = Meeting(Plane(Frame.WORLD), Sphere(Frame(Vec3(0.0, 0.0, 1.0), Vec3.X, Vec3.Y), 2.0))
        val nowhere = Vec3(Double.NaN, Double.NaN, Double.NaN)
        val refused = assertFailsWith<FailureException> { meeting.lost(nowhere, Message.of(", its last steps")) }
        assertTrue(refused.failure.said.written(Notation.DEFAULT).contains("no number"), refused.failure.said.written(Notation.DEFAULT))
        assertTrue(refused.failure.at.isEmpty(), "no place to show")
    }
}
