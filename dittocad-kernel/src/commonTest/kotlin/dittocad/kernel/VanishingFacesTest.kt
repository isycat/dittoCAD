package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.tan
import kotlin.test.Test

/** Shells whose walls leave no room for a face: the hollow has none of it, its neighbours meeting where it was. */
class VanishingFacesTest {
    /**
     * A needle turned about Z: a pin of radius 1 and 10 long, then a cone 9 long down to a flat tip of radius 0.05,
     * shelled 0.5 open at its foot. The cone moved in comes to its point well short of the tip moved in, so the tip
     * has no wall of its own: the hollow is a pin of radius 0.5 up to where the cone moved in narrows to it, then
     * that cone to its point.
     */
    @Test
    fun aNeedlesFlatTipVanishesInsideItsShell() {
        val (radius, tip, pin, cone) = listOf(1.0, 0.05, 10.0, 9.0)
        val t = 0.5
        val needle = Solids.revolve(
            Profile(
                ProfileLoop.Path(
                    Vec2(0.0, 0.0),
                    listOf(
                        Segment.LineTo(Vec2(radius, 0.0)),
                        Segment.LineTo(Vec2(radius, pin)),
                        Segment.LineTo(Vec2(tip, pin + cone)),
                        Segment.LineTo(Vec2(0.0, pin + cone)),
                        Segment.LineTo(Vec2(0.0, 0.0)),
                    ),
                ),
            ),
            Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            2 * PI,
            "n",
        ).orThrow()
        val foot = needle.faces.single { it.surface is Plane && it.bounds.maxZ < pin }
        val half = atan((radius - tip) / cone)
        val inner = radius - t
        // The cone moved in: radius 1 − t / cos α at the pin's end, narrowing by tan α a unit up.
        val atPinEnd = radius - t / cos(half)
        val meets = pin + (atPinEnd - inner) / tan(half)
        val point = pin + atPinEnd / tan(half)
        val hollow = PI * inner * inner * (meets + (point - meets) / 3)
        val body = PI * radius * radius * pin + PI * cone / 3 * (radius * radius + radius * tip + tip * tip)
        assertNear(
            body - hollow,
            checkedProperties(Shells.shell(needle, t, setOf(foot.name), "s").orThrow()).volume,
            what = "the needle's walls, its tip solid",
        )
    }
}
