package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.joinCones
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.withEdges
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class JoinedConesTest {
    private val precision = Tolerance.DEFAULT
    private val profile = Profile.polygon(
        listOf(Vec2(2.0, 0.0), Vec2(6.0, 0.0), Vec2(5.0, 2.0), Vec2(3.0, 4.0), Vec2(2.0, 4.0)),
    )
    private val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
    private val sector = Solids.revolve(profile, Frame.WORLD, axis, PI / 2, "rim").orThrow()

    @Test
    fun onlyPairsAtTheRimAreMet() {
        val slice = box(10.0, 1.0, 10.0, Vec3(0.0, 1.5, -8.0), "slice")
        val pairs = listOf(10, 1000).map { count ->
            val remote = List(count) { i -> box(1.0, 1.0, 1.0, Vec3.X * (20.0 + 2.0 * i), "other$i") }
            val stock = Body(sector.faces + remote.flatMap { it.faces })
            val before = BooleanWork.pairs
            val hit = Booleans.intersect(stock, slice).orThrow()
            assertTrue(checkedProperties(hit).volume > 0.0)
            BooleanWork.pairs - before
        }
        assertTrue(pairs.first() > 0)
        assertEquals(pairs.first(), pairs.last())
    }

    @Test
    fun aLooseCircularRimIsRebuiltFromItsTwoCones() {
        val rim = sector.edges.single { it.curve is Circle && sector.facesOn(it).all { f -> f.surface is Cone } }
        val circle = rim.curve as Circle
        val shifted = Circle(circle.frame, circle.radius + 0.002)
        val off = Edge(shifted, rim.start, rim.end, rim.startVertex, rim.endVertex)
        val changes = mapOf(rim to (off to false))
        val loose = Body(sector.faces.map { it.withEdges(changes) })
        assertTrue(loose.fit > precision.linear)
        val repaired = loose.joinCones(precision)
        assertTrue(repaired.fit <= precision.linear)
        assertEquals(checkedProperties(sector).volume, checkedProperties(repaired).volume, precision.linear)
        assertSame(sector, sector.joinCones(precision))
    }
}
