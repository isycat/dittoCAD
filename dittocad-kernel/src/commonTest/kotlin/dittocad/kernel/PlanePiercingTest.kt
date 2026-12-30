package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.CheckWork
import dittocad.kernel.check.Piercings
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PlanePiercingTest {
    private val fit = Tolerance.DEFAULT

    private fun work(count: Int): List<Long> {
        val holes = List(count) { i -> Profile.circle(0.025, Vec2(1.0 + i % 40 * 0.1, 1.0 + i / 40 * 0.1)).outer }
        val stock = Solids.extrude(Profile.rectangle(6.0, 5.0).copy(holes = holes), Frame.WORLD, 4.0, "box").orThrow()
        val edge = Blends.edgesBetween(stock, FaceName("box.side0"), FaceName("box.side1"))
        val startChamfer = CheckWork.piercingPairs
        val chamfered = Blends.chamfer(stock, edge, 0.5, "bevel").orThrow()
        val chamfer = CheckWork.piercingPairs - startChamfer
        assertEquals(stock.faces.size + 1, chamfered.faces.size)
        val bent = Blends.filletMade(stock, edge, 1.5, "bend").orThrow()
        val arc = assertNotNull(bent.faceCalled(FaceName("box.top"))).edges.single { it.curve !is Line && !it.isClosed }
        val start = CheckWork.piercingPairs
        val made = Blends.filletMade(bent, listOf(arc), 0.5, "round", chain = true).orThrow()
        val pairs = CheckWork.piercingPairs - start
        assertEquals(count + 1, assertNotNull(made.faceCalled(FaceName("box.top"))).loops.size)
        val pick = bent.faces.single { it.name.value.startsWith("bend") }
        val startRemoval = CheckWork.piercingPairs
        val restored = Rounds.remove(bent, setOf(pick.name)).orThrow()
        val removal = CheckWork.piercingPairs - startRemoval
        assertEquals(stock.properties.volume, restored.properties.volume, fit.linear)
        return listOf(chamfer, pairs, removal)
    }

    @Test
    fun aTrimOfTheTopSkipsTheEdgesOfHolesEndingThere() {
        val local = work(10)
        assertTrue(local.all { it > 0 })
        assertEquals(local, work(1_000))
    }

    @Test
    fun aPlaneStillSeesAnEdgePassingThroughIt() {
        val post = box(1.0, 1.0, 4.0, Vec3(1.0, 1.0, 0.25), "post")
        val plate = box(4.0, 4.0, 1.0, name = "plate")
        val top = assertNotNull(plate.faceCalled(FaceName("plate.top")))
        val void = post.faces.map { face -> Face(face.surface, !face.forward, face.loops.map { it.reversed() }, face.name) }
        val body = Body(void + plate.faces)
        val probe = Piercings(fit)
        val made = assertNotNull(probe.of(body, listOf(top)))
        assertEquals(top, made.face)
        assertEquals(assertNotNull(probe.of(body)).at, made.at)
    }
}
