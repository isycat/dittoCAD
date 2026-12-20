package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Decompositions
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.Tubes
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertTrue

/** Decompositions and Tubes handle bodies containing closed edgeless faces without throwing. */
class DecompositionsTest {
    private fun sphereAt(centre: Vec3, radius: Double, name: String): Body = Solids.revolve(
        Profile(
            ProfileLoop.Path(
                Vec2(0.0, -radius),
                listOf(Segment.ArcTo(Vec2(0.0, radius), Vec2(0.0, 0.0), true), Segment.LineTo(Vec2(0.0, -radius))),
            ),
        ),
        Frame(centre, Vec3.X, Vec3.Y),
        Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
        TWO_PI,
        name,
    ).orThrow()

    private fun torusAt(centre: Vec3, major: Double, minor: Double, name: String): Body = Solids.revolve(
        Profile(ProfileLoop.Round(Vec2(major, 0.0), minor)),
        Frame(centre, Vec3.X, Vec3.Z),
        Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
        TWO_PI,
        name,
    ).orThrow()

    @Test
    fun edgelessSphereAndCavitiesDoNotThrow() {
        val ball = sphereAt(Vec3(12.0, 20.0, 20.0), 4.0, "S1")
        assertTrue(ball.faces.any { it.edges.isEmpty() }, "a whole sphere has an edgeless face")
        Decompositions.of(ball).also { if (it is Outcome.Done) it.value.toList() }

        val block = Solids.box(Vec3(40.0, 40.0, 40.0), "B").orThrow()
        val withTwoSpheres = Booleans.subtract(
            Booleans.subtract(block, ball).orThrow(),
            sphereAt(Vec3(28.0, 20.0, 20.0), 4.0, "S2"),
        ).orThrow()
        assertTrue(withTwoSpheres.faces.count { it.edges.isEmpty() } >= 2, "both cavities are edgeless faces")
        Decompositions.of(withTwoSpheres).also { if (it is Outcome.Done) it.value.toList() }

        val hole = Solids.cylinder(3.0, 60.0, "H", Frame(Vec3(28.0, 20.0, -10.0), Vec3.X, Vec3.Y)).orThrow()
        val withSphereAndHole = Booleans.subtract(
            Booleans.subtract(block, ball).orThrow(),
            hole,
        ).orThrow()
        assertTrue(withSphereAndHole.faces.any { it.edges.isEmpty() }, "the spherical cavity is edgeless")
        Decompositions.of(withSphereAndHole).also { if (it is Outcome.Done) it.value.toList() }
    }

    @Test
    fun edgelessTorusCavityDoesNotThrowInTubesOrDecompositions() {
        val cylinder = Solids.cylinder(20.0, 40.0, "C").orThrow()
        val cavity = torusAt(Vec3(0.0, 0.0, 20.0), 10.0, 3.0, "T")
        val hollow = Booleans.subtract(cylinder, cavity).orThrow()
        assertTrue(hollow.faces.any { it.edges.isEmpty() }, "the toroidal cavity is edgeless")
        assertTrue(Tubes.of(hollow) is Outcome.Failed, "a cylinder with a toroidal cavity is not a bent bar")
        Decompositions.of(hollow).also { if (it is Outcome.Done) it.value.toList() }
    }
}
