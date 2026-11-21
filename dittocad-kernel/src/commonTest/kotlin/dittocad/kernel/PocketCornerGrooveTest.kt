package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.Wedges
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

/** The tolerance a file's part is worked at where its edges lie a micron off its faces, as a 3D-printed case's do. */
private val FILE = Tolerance(linear = 1.185e-3)

/**
 * A pocket's inside corners rounded at 4 mm, a groove across the top of one wall passing just beside where the corner's
 * ball touches that wall, as the nozzle case's hinge grooves do. Put back at another radius by its wedges, the corner's
 * ball and fillets meet the wall within the tolerance over strips a tenth of a millimetre wide, and the groove's wall
 * crosses them there. Pieces each cut from their own cube or prism, joined on one by one, met each other tangent within
 * those strips, and a corner of the ball's cube whose two edges leave it together was taken for the point where the groove
 * crosses them a twentieth of a millimetre on: at 4.03, 4.05 and 4.07 mm the faces' boundaries did not close, at 4.01 and
 * 4.1 mm they did. Every radius goes back, as the edges rounded at that radius and grooved again would be.
 */
class PocketCornerGrooveTest {
    private fun box(size: Vec3, at: Vec3, name: String) = Solids.box(size, name, Frame(at, Vec3.X, Vec3.Y), FILE).orThrow()

    private val sharp: Body = Booleans.subtract(
        box(Vec3(90.0, 40.0, 8.0), Vec3(-45.0, 5.0, 0.0), "block"),
        box(Vec3(80.0, 30.0, 12.0), Vec3(-40.0, 10.0, 3.0), "pocket"),
        FILE,
    ).orThrow()

    private val groove = Solids.cylinder(2.2, 12.0, "groove", Frame(Vec3(-34.0, 3.0, 8.0), Vec3.X, Vec3(0.0, 0.0, -1.0)), FILE).orThrow()

    /** The pocket with its inside edges rounded at [radius], then grooved. */
    private fun grooved(radius: Double): Body {
        val inside = sharp.edges.filter { edge -> edge.midpoint.let { it.x in -40.1..40.1 && it.y in 9.9..40.1 && it.z < 7.9 } }
        return Booleans.subtract(Blends.fillet(sharp, inside, radius, "round").orThrow(), groove, FILE).orThrow()
    }

    @Test
    fun theGroovedCornerGoesBackAtEveryRadius() {
        val body = grooved(4.0)
        val rounds = Rounds.of(body)
        val chain = rounds.filter { it.face in rounds.first().chain }
        val taken = Rounds.remove(body, setOf(chain.first().face)).orThrow()
        val wrong = RADII.mapNotNull { radius ->
            when (val made = outcomeOf { Wedges.rounded(taken, body, chain, radius, FILE) }) {
                is Outcome.Failed -> "$radius refused: ${made.failure.message}"
                is Outcome.Done -> {
                    val again = grooved(radius)
                    val expected = MassProperties.of(again).volume
                    val volume = MassProperties.of(made.value).volume
                    val findings = BodyCheck.findings(made.value, FILE)
                    when {
                        findings.isNotEmpty() -> "$radius is not sound at the tolerance it is worked at: ${findings.first()}"
                        abs(volume - expected) > CLOSE -> "$radius has volume $volume, not $expected"
                        made.value.faces.size != again.faces.size -> "$radius has ${made.value.faces.size} faces, not ${again.faces.size}"
                        else -> null
                    }
                }
            }
        }
        assertEquals(emptyList(), wrong)
    }

    private companion object {
        /** 4.03, 4.05 and 4.0683 (a ball moved out by 0.05 mm) were refused; 4.01 and 4.1 went back. */
        val RADII = listOf(3.93, 3.97, 4.01, 4.03, 4.05, 4.068301270189222, 4.1)
        const val CLOSE = 1e-3
    }
}
