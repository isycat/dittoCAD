package dittocad.kernel.blend

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A low fin along a rod, chamfered along its crest: a chamfer larger than the fin would take all of it and leave no bevel. */
class ChamferWithoutBevelTest {
    private val rod = Solids.cylinder(3.3, 2.0, "rod").orThrow()
    private val fin = listOf(Vec2(3.2, -0.12), Vec2(3.42, 0.0), Vec2(3.2, 0.12)).let {
        Solids.extrude(Profile.polygon(it), Frame.WORLD, 2.0, "fin").orThrow()
    }
    private val body = Booleans.union(rod, fin).orThrow()
    private val crest = body.edges.minBy { it.midpoint.distanceTo(Vec3(3.42, 0.0, 1.0)) }

    private fun volumeOf(size: Double) = Blends.chamfer(body, listOf(crest), size, "crest").orThrow().let { MassProperties.of(it).volume }

    @Test
    fun aChamferWithinTheFinIsMade() = assertTrue(volumeOf(0.03) in MassProperties.of(rod).volume..MassProperties.of(body).volume)

    @Test
    fun oneThatWouldTakeTheWholeFinIsRefused() {
        assertIs<Outcome.Failed>(Blends.chamfer(body, listOf(crest), 0.5, "crest"))
    }
}
