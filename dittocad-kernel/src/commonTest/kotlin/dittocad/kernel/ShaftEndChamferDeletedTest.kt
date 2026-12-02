package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Heals
import dittocad.kernel.geometry.Cone
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A shaft's end chamfered round its whole rim and the chamfer deleted (Wabeco Pignon d'avance's Chamfer resized: its
 * shaft's chamfered end, a cone between the shaft's side and its flat end, each a single circle): the side and the end
 * run on to meet in the rim again. It was refused: "the faces round them do not close the gap they leave".
 */
class ShaftEndChamferDeletedTest {
    @Test
    fun aChamferRoundAShaftsEndComesOff() {
        val shaft = cylinder(12.5, 50.0, Frame(Vec3(0.0, 0.0, 0.0), Vec3.X, Vec3.Y), "shaft")
        val rim = shaft.edges.single { it.isClosed && abs(it.midpoint.z) < 1e-9 }
        val chamfered = Blends.chamfer(shaft, listOf(rim), 1.0, "chamfer").orThrow()
        val cone = chamfered.faces.single { it.surface is Cone }
        val bare = Heals.deleteFaces(chamfered, setOf(cone.name)).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(bare), "a sound solid")
        assertNear(PI * 12.5 * 12.5 * 50.0, bare.properties.volume, 1e-9, "volume:")
    }
}
