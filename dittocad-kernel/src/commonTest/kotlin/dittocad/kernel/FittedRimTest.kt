package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.TurnedSections
import dittocad.kernel.construct.fittedNeighbours
import dittocad.kernel.construct.restoreFittedRounds
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FittedRimTest {
    private val fit = Tolerance.DEFAULT
    private val height = 12.0
    private val radius = 8.0
    private val back = 2.0
    private val stock = cylinder(radius, height)
    private val rim = stock.edges.single { it.midpoint.z == height && it.curve is Circle }
    private val rounded = Blends.fillet(stock, listOf(rim), back, "rim").orThrow()

    private fun spline(): BSplineSurface {
        val unit = Circle(Frame.WORLD, 1.0)
        val ring = unit.asSpline(0.0, 2 * PI, fit.linear)
        val turn = unit.asSpline(0.0, PI / 2, fit.linear)
        val net = ring.points.map { radial ->
            turn.points.map { point ->
                radial * (radius - back + point.x * back) + Vec3.Z * (height - back + point.y * back)
            }
        }
        val weights = checkNotNull(ring.weights).map { w -> checkNotNull(turn.weights).map { it * w } }
        return BSplineSurface(ring.degree, turn.degree, ring.knots, turn.knots, net, weights)
    }

    private val file = Body(rounded.faces.map { if (it.surface is Torus) Face(spline(), true, it.loops, it.name) else it })
    private val chain = Rounds.withSwept(rounded)
    private val picked = chain.single().face
    private val sharp = Rounds.remove(rounded, setOf(picked)).orThrow()

    @Test
    fun aFittedRimKeepsItsSurfaceAndTrimsWhenPutBack() {
        val edge = sharp.edges.single { it.midpoint.z == height && it.curve is Circle }
        val recut = Blends.fillet(sharp, listOf(edge), back, "rim").orThrow()
        assertNull(TurnedSections.matched(file, recut, fit.linear).getValue(picked))
        val made = checkNotNull(sharp.restoreFittedRounds(file, chain, fit))
        assertTrue(TurnedSections.matched(file, made, fit.linear).all { it.key == it.value })
        assertTrue(TurnedSections.matched(made, file, fit.linear).all { it.key == it.value })
        assertEquals(emptyList(), BodyCheck.findings(made))
    }

    @Test
    fun theOriginalTrimsCannotReplaceAnEditedSupport() {
        val changed = cylinder(radius + back, height)
        assertNull(changed.restoreFittedRounds(file, chain, fit))
    }

    @Test
    fun sewingThePatchKeepsUnrelatedChanges() {
        val counts = listOf(10, 1000).map { n ->
            val others = (1..n).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (radius + it * back), "box$it").faces }
            val edited = Body(sharp.faces + others)
            val before = fittedNeighbours.count
            val made = checkNotNull(edited.restoreFittedRounds(file, chain, fit))
            assertEquals(file.faces.size + others.size, made.faces.size)
            assertTrue(made.faceCalled(others.last().name) === others.last())
            fittedNeighbours.count - before
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
