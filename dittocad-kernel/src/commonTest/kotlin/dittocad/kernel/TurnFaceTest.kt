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
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** A flat face turned about one of its edges or any line not square to it, the faces round it meeting it anew. */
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
    fun aLineAcrossItsMiddleTiltsTheTopKeepingTheVolume() {
        val middle = Line(Vec3(0.0, 15.0, 20.0), Vec3.X)
        val turned = Shells.turnFace(box(40.0, 30.0, 20.0), top, middle, angle).orThrow()
        assertNear(40.0 * 30.0 * 20.0, checkedProperties(turned).volume, what = "as much rises at the back as falls at the front")
    }

    @Test
    fun aLineOffTheFaceTurnsItsPlaneAboutThatLine() {
        val below = Line(Vec3(0.0, 0.0, 10.0), Vec3.X)
        val turned = Shells.turnFace(box(40.0, 30.0, 20.0), top, below, angle).orThrow()
        val plane = turned.faces.single { it.name == top }.surface as Plane
        assertEquals(cos(angle), abs(plane.frame.z dot Vec3.Z), 1e-12, "leaning by the angle")
        // The top's front edge, 10 above the line, goes round it to where the turn takes it.
        assertEquals(0.0, plane.signedDistance(Vec3(5.0, -10.0 * sin(angle), 10.0 + 10.0 * cos(angle))), 1e-9, "turned about the line")
    }

    @Test
    fun aLineSquareToTheFaceOrARightAngleIsRefused() {
        assertIs<Outcome.Failed>(
            Shells.turnFace(box(40.0, 30.0, 20.0), top, Line(Vec3(5.0, 5.0, 0.0), Vec3.Z), angle),
            "a spin in its plane",
        )
        assertIs<Outcome.Failed>(Shells.turnFace(box(40.0, 30.0, 20.0), top, hinge, PI / 2))
    }
}
