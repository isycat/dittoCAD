package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Prisms
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** The prisms flat faces sweep of themselves, out of their bodies or into them. */
class PrismsTest {
    private val block = box(40.0, 40.0, 20.0)
    private val top = block.faces.single { it.name == FaceName("box.top") }

    @Test
    fun aFacePulledSweepsOutOfItsBodyAndPushedSweepsIntoIt() {
        val pulled = Prisms.of(top, 5.0, "pull").orThrow()
        assertSolid(pulled, 40.0 * 40.0 * 5.0, 2 * 1600.0 + 4 * 40.0 * 5.0, faces = 6)
        assertNear(25.0, pulled.bounds.max.z)
        val pushed = Prisms.of(top, -5.0, "push").orThrow()
        assertNear(15.0, pushed.bounds.min.z)
        assertNear(20.0, pushed.bounds.max.z)
        val bottom = block.faces.single { it.name == FaceName("box.bottom") }
        assertNear(-3.0, Prisms.of(bottom, 3.0, "under").orThrow().bounds.min.z, what = "the bottom's outward normal points down")
    }

    @Test
    fun aFaceWithAHoleSweepsItsHoleToo() {
        val drilled = Booleans.subtract(block, cylinder(5.0, 40.0, Frame(Vec3(20.0, 20.0, -10.0), Vec3.X, Vec3.Y))).orThrow()
        val face = drilled.faces.single { it.name == FaceName("box.top") }
        val prism = Prisms.of(face, 5.0, "pull").orThrow()
        assertNear((1600.0 - PI * 25.0) * 5.0, MassProperties.of(prism).volume)
    }

    @Test
    fun aCurvedFaceIsRefused() {
        val side = cylinder(5.0, 10.0).faces.single { it.name == FaceName("cylinder.side0") }
        val failure = assertIs<Outcome.Failed>(Prisms.of(side, 2.0, "pull")).failure
        assertEquals(FailureKind.INVALID_INPUT, failure.kind, failure.message)
    }
}
