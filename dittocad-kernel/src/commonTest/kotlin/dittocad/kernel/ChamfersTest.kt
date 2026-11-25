package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Chamfers
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every chamfer of a body is found, a file's as one made here, and no face that only looks like one. */
class ChamfersTest {
    private fun edge(body: Body, a: String, b: String) = Blends.edgesBetween(body, FaceName(a), FaceName(b))

    private val box = Solids.box(Vec3(60.0, 40.0, 20.0), "F1").orThrow()

    @Test
    fun eachChamferOfABoxsTopIsOneChamferBetweenTheTopAndASide() {
        val chamfered = Blends.chamfer(box, (0..3).flatMap { edge(box, "F1.top", "F1.side$it") }, 3.0, "F2").orThrow()
        val found = Chamfers.of(chamfered)
        assertEquals(4, found.size, "the four chamfers, the top that lies between them none: ${found.map { c -> c.map { it.faces } }}")
        found.forEach { cut ->
            val chamfer = cut.single()
            assertTrue(FaceName("F1.top") in chamfer.first + chamfer.second, "${chamfer.first} ${chamfer.second}")
            assertNear(3.0, chamfer.distances.first, relative = 1e-9, what = "its distance")
        }
    }

    @Test
    fun aBoxAndAPrismHaveNoChamfers() {
        val hexagon = (0 until 6).map { Vec2(10.0 * cos(it * PI / 3), 10.0 * sin(it * PI / 3)) }
        val prism = Solids.extrude(Profile.polygon(hexagon), Frame.WORLD, 15.0, "F1").orThrow()
        assertTrue(Chamfers.of(box).isEmpty())
        assertTrue(Chamfers.of(prism).isEmpty(), "the faces round a prism lie between each other, none nearer its edge")
    }
}
