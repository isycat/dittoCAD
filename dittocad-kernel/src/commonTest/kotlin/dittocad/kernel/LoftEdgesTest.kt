package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.area
import dittocad.kernel.construct.LoftSection
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.RuledWork
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LoftEdgesTest {
    private val flareRadius = 14.0
    private val width = 32.0
    private val height = 28.0
    private val size = 1.0

    private enum class Pick { RIM, RIM_EDGE, BOTTOM, BOTTOM_EDGE, SIDE, SIDES, JOIN, JOIN_EDGE }

    private enum class Form { COLUMN, TAPER, LEAN, SPLAY, TUBE, CONE, ROUND, FLARE, FUNNEL, NECK }

    private fun rectangle(x: Double, y: Double) = Profile.rectangle(x, y, Vec2(-x / 2, -y / 2))

    private fun loft(form: Form): Body {
        val foot = when (form) {
            Form.TUBE, Form.CONE, Form.NECK -> Profile.circle(12.0)
            Form.FUNNEL -> Profile.circle(8.0)
            else -> rectangle(width, 24.0)
        }
        val cap = when (form) {
            Form.COLUMN, Form.TUBE -> foot
            Form.TAPER, Form.LEAN -> rectangle(24.0, 16.0)
            Form.SPLAY -> rectangle(40.0, 16.0)
            Form.CONE, Form.ROUND -> Profile.circle(8.0)
            Form.FLARE -> Profile.circle(flareRadius)
            Form.FUNNEL -> rectangle(width, 24.0)
            Form.NECK -> Profile.circle(6.0)
        }
        val offset = if (form == Form.LEAN) Vec3.X * 5.0 else Vec3.ZERO
        val top = Frame(Vec3.Z * height + offset, Vec3.X, Vec3.Y)
        val middle = if (form == Form.NECK) {
            listOf(LoftSection.Planar(Profile.circle(7.0), Frame(Vec3.Z * (height / 2), Vec3.X, Vec3.Y)))
        } else {
            emptyList()
        }
        val sections = listOf(LoftSection.Planar(foot, Frame.WORLD)) + middle + LoftSection.Planar(cap, top)
        return Solids.loft(sections, "loft").orThrow()
    }

    private fun base(): Body {
        val below = Frame(Vec3.Z * -8.0, Vec3.X, Vec3.Y)
        return Solids.extrude(rectangle(64.0, 56.0), below, 8.0, "base").orThrow()
    }

    private fun selection(part: Body, pick: Pick): Pair<Body, List<Edge>> {
        val top = part.facesCalled(FaceName("loft.end")).single().edges
        val bottom = part.facesCalled(FaceName("loft.start")).single().edges
        return when (pick) {
            Pick.RIM -> part to top
            Pick.RIM_EDGE -> part to top.take(1)
            Pick.BOTTOM -> part to bottom
            Pick.BOTTOM_EDGE -> part to bottom.take(1)
            Pick.SIDE, Pick.SIDES -> {
                val sides = part.edges - top.toSet() - bottom.toSet()
                part to if (pick == Pick.SIDE) sides.take(1) else sides
            }
            Pick.JOIN, Pick.JOIN_EDGE -> {
                val joined = Booleans.union(base(), part).orThrow()
                val floor = joined.facesCalled(FaceName("base.top")).single()
                val edges = floor.edges.filter { edge -> joined.facesOn(edge).any { it.name.value.startsWith("loft.") } }
                joined to if (pick == Pick.JOIN_EDGE) edges.take(1) else edges
            }
        }
    }

    private fun fillet(form: Form, pick: Pick) {
        val (body, edges) = selection(loft(form), pick)
        val made = Blends.fillet(body, edges, size, "roll").orThrow()
        checkBlend(body, made, edges, pick, "roll")
    }

    private fun chamfer(form: Form, pick: Pick) {
        val (body, edges) = selection(loft(form), pick)
        val made = Blends.chamfer(body, edges, size, "cut").orThrow()
        checkBlend(body, made, edges, pick, "cut")
        if (form == Form.FLARE && pick == Pick.RIM) checkCap(made)
    }

    private fun checkBlend(body: Body, made: Body, edges: List<Edge>, pick: Pick, name: String) {
        assertTrue(edges.isNotEmpty())
        assertEquals(emptyList(), BodyCheck.findings(made))
        val change = made.properties.volume - body.properties.volume
        assertTrue(if (pick == Pick.JOIN || pick == Pick.JOIN_EDGE) change > 0 else change < 0)
        edges.forEach { edge ->
            val supports = body.facesOn(edge).map { it.name.value }.sorted().joinToString("|")
            assertTrue(made.facesCalled(FaceName("$name[$supports]")).isNotEmpty(), supports)
        }
    }

    private fun checkCap(made: Body) {
        val cap = made.facesCalled(FaceName("loft.end")).single()
        val radius = flareRadius - size
        assertNear(PI * radius * radius, cap.area())
        cap.edges.forEach { assertNear(radius, (it.midpoint - Vec3.Z * height).length) }
    }

    @Test
    fun filletColumnRim() = fillet(Form.COLUMN, Pick.RIM)

    @Test
    fun chamferColumnBottomEdge() = chamfer(Form.COLUMN, Pick.BOTTOM_EDGE)

    @Test
    fun filletColumnSide() = fillet(Form.COLUMN, Pick.SIDE)

    @Test
    fun chamferTaperRimEdge() = chamfer(Form.TAPER, Pick.RIM_EDGE)

    @Test
    fun filletTaperSides() = fillet(Form.TAPER, Pick.SIDES)

    @Test
    fun chamferTaperJoin() = chamfer(Form.TAPER, Pick.JOIN)

    @Test
    fun filletLeanRim() = fillet(Form.LEAN, Pick.RIM)

    @Test
    fun chamferLeanSide() = chamfer(Form.LEAN, Pick.SIDE)

    @Test
    fun filletLeanJoinEdge() = fillet(Form.LEAN, Pick.JOIN_EDGE)

    @Test
    fun chamferSplayRimEdge() = chamfer(Form.SPLAY, Pick.RIM_EDGE)

    @Test
    fun filletSplayBottom() = fillet(Form.SPLAY, Pick.BOTTOM)

    @Test
    fun chamferSplaySide() = chamfer(Form.SPLAY, Pick.SIDE)

    @Test
    fun filletTubeRim() = fillet(Form.TUBE, Pick.RIM)

    @Test
    fun chamferTubeBottom() = chamfer(Form.TUBE, Pick.BOTTOM)

    @Test
    fun filletTubeJoin() = fillet(Form.TUBE, Pick.JOIN)

    @Test
    fun chamferConeRim() = chamfer(Form.CONE, Pick.RIM)

    @Test
    fun filletConeBottom() = fillet(Form.CONE, Pick.BOTTOM)

    @Test
    fun chamferConeJoin() = chamfer(Form.CONE, Pick.JOIN)

    @Test
    fun filletRoundRim() = fillet(Form.ROUND, Pick.RIM)

    @Test
    fun chamferRoundBottomEdge() = chamfer(Form.ROUND, Pick.BOTTOM_EDGE)

    @Test
    fun filletRoundSides() = fillet(Form.ROUND, Pick.SIDES)

    @Test
    fun chamferFlareRim() = chamfer(Form.FLARE, Pick.RIM)

    @Test
    fun filletFlareBottom() = fillet(Form.FLARE, Pick.BOTTOM)

    @Test
    fun chamferFlareSide() = chamfer(Form.FLARE, Pick.SIDE)

    @Test
    fun filletFunnelRimEdge() = fillet(Form.FUNNEL, Pick.RIM_EDGE)

    @Test
    fun chamferFunnelBottom() = chamfer(Form.FUNNEL, Pick.BOTTOM)

    @Test
    fun filletFunnelSides() = fillet(Form.FUNNEL, Pick.SIDES)

    @Test
    fun chamferNeckRim() = chamfer(Form.NECK, Pick.RIM)

    @Test
    fun filletNeckBottom() = fillet(Form.NECK, Pick.BOTTOM)

    @Test
    fun chamferNeckJoin() = chamfer(Form.NECK, Pick.JOIN)

    @Test
    fun distantBoxesDoNotChangeTheRimSearch() {
        val counts = listOf(10, 1000).map { count ->
            val part = loft(Form.FLARE)
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (width + 2.0 * it), "far$it").faces }
            val body = Body(part.faces + boxes)
            val edges = body.facesCalled(FaceName("loft.end")).single().edges
            forgetLately()
            val before = RuledWork.feet
            val made = Blends.chamfer(body, edges, size, "cut").orThrow()
            val feet = RuledWork.feet - before
            checkCap(made)
            assertEquals(boxes.last(), made.faceCalled(boxes.last().name))
            feet
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
