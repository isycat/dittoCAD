package dittocad.kernel

import dittocad.kernel.construct.Shells
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** A flat face turned about a line in it, as about one of its edges, the faces round it meeting it anew. */
class TurnFaceTest {
    private val angle = 10 * PI / 180
    private val top = FaceName("box.top")

    // The box's top, 40 by 30 at 20 up, turned about its edge along x at the front.
    private val hinge = Line(Vec3(0.0, 0.0, 20.0), Vec3.X)

    @Test
    fun aBlocksTopTurnedAboutItsFrontEdgeRisesToTheBack() {
        val turned = Shells.turnFace(box(40.0, 30.0, 20.0), top, hinge, angle).orThrow()
        assertNear(40.0 * (30.0 * 20.0 + 30.0 * 30.0 * tan(angle) / 2), checkedProperties(turned).volume, what = "a wedge on the box")
        val face = turned.faces.single { it.name == top }
        val normal = (face.surface as Plane).frame.z
        assertEquals(cos(angle), abs(normal dot Vec3.Z), 1e-12, "leaning by the angle")
        assertEquals(0.0, (face.surface as Plane).signedDistance(Vec3(17.0, 0.0, 20.0)), 1e-12, "through its hinge")
    }

    @Test
    fun turningTheOtherWayLowersTheBackAndTurningBackRestoresTheBox() {
        val lowered = Shells.turnFace(box(40.0, 30.0, 20.0), top, hinge, -angle).orThrow()
        assertNear(40.0 * (30.0 * 20.0 - 30.0 * 30.0 * tan(angle) / 2), checkedProperties(lowered).volume, what = "a wedge off the box")
        val none = Shells.turnFace(box(40.0, 30.0, 20.0), top, hinge, 0.0).orThrow()
        assertNear(40.0 * 30.0 * 20.0, checkedProperties(none).volume, what = "no turn")
    }

    @Test
    fun aHingeOffTheFaceOrARightAngleIsRefused() {
        val off = Shells.turnFace(box(40.0, 30.0, 20.0), top, Line(Vec3(0.0, 0.0, 10.0), Vec3.X), angle)
        assertIs<Outcome.Failed>(off, "a line below the top is not in it")
        assertIs<Outcome.Failed>(Shells.turnFace(box(40.0, 30.0, 20.0), top, hinge, PI / 2))
    }
}
