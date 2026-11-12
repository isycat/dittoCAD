package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Solids as a file brings its turned and swept faces: one rational B-spline face round, closed in u, its seam an edge
 * used both ways, between two flat ends. Cut in two by a box, both parts are sound solids that hold what the whole did.
 */
class TubeBooleanTest {
    /** A circle of [radius] about [centre] in the plane of [out] and [up]: one section of a tube. */
    private class Section(val centre: Vec3, val out: Vec3, val up: Vec3, val radius: Double)

    /** The side of a tube through [sections]: a rational quadratic once round each in four pieces, a cubic from each to the next. */
    private fun sideOf(sections: List<Section>): BSplineSurface {
        val net = ROUND.map { (y, z) -> sections.map { it.centre + (it.out * y + it.up * z) * it.radius } }
        val weights = ROUND.indices.map { i -> sections.map { if (i % 2 == 0) 1.0 else sqrt(0.5) } }
        return BSplineSurface(2, 3, ROUND_KNOTS, cubicKnots(sections.size - 3), net, weights)
    }

    /** A tube through [sections], its side one face round with its seam an edge. */
    private fun tube(sections: List<Section>): Body {
        val side = sideOf(sections)
        val (first, last) = sections.first() to sections.last()
        val (foot, head) = Vertex(side.net.first().first()) to Vertex(side.net.first().last())
        val circle = { at: Section, on: Vertex -> Edge(Circle(Frame(at.centre, at.out, at.up), at.radius), 0.0, TWO_PI, on, on) }
        val seam = BSplineCurve(3, side.knotsV, side.net.first()).let { Edge(it, it.from, it.to, foot, head) }
        val (low, high) = circle(first, foot) to circle(last, head)
        val round = listOf(Coedge(low, true), Coedge(seam, true), Coedge(high, false), Coedge(seam, false))
        return Body(
            listOf(
                Face(side, true, listOf(Loop(round)), FaceName("side")),
                Face(Plane(Frame(first.centre, first.up, first.out)), true, listOf(Loop(listOf(Coedge(low, false)))), FaceName("foot")),
                Face(Plane(Frame(last.centre, last.out, last.up)), true, listOf(Loop(listOf(Coedge(high, true)))), FaceName("head")),
            ),
        )
    }

    /**
     * A tube through [sections], its side two faces that meet along the lines a quarter and three quarters of the way
     * round: one lies across the seam of their surface, where its parameters start again, with no edge there.
     */
    private fun tubeInTwo(sections: List<Section>): Body {
        val side = sideOf(sections)
        val (first, last) = sections.first() to sections.last()
        val along = listOf(QUARTER_ROW, 3 * QUARTER_ROW).map { row ->
            BSplineCurve(3, side.knotsV, side.net[row]).let { Edge(it, it.from, it.to, Vertex(it.point(it.from)), Vertex(it.point(it.to))) }
        }
        val half = { at: Section, from: Edge, to: Edge, end: (Edge) -> Vertex ->
            val turned = if (from === along.first()) PI / 2 else 3 * PI / 2
            Edge(Circle(Frame(at.centre, at.out, at.up), at.radius), turned, turned + PI, end(from), end(to))
        }
        val low = listOf(half(first, along[0], along[1], Edge::startVertex), half(first, along[1], along[0], Edge::startVertex))
        val high = listOf(half(last, along[0], along[1], Edge::endVertex), half(last, along[1], along[0], Edge::endVertex))
        val patch = { at: Int ->
            listOf(Coedge(low[at], true), Coedge(along[1 - at], true), Coedge(high[at], false), Coedge(along[at], false))
        }
        return Body(
            listOf(
                Face(side, true, listOf(Loop(patch(0))), FaceName("side away from the seam")),
                Face(side, true, listOf(Loop(patch(1))), FaceName("side across the seam")),
                Face(
                    Plane(Frame(first.centre, first.up, first.out)),
                    true,
                    listOf(
                        Loop(
                            low.reversed().map {
                                Coedge(it, false)
                            },
                        ),
                    ),
                    FaceName("foot"),
                ),
                Face(Plane(Frame(last.centre, last.out, last.up)), true, listOf(Loop(high.map { Coedge(it, true) })), FaceName("head")),
            ),
        )
    }

    private fun barrelSections(): List<Section> = (0 until BARREL_SECTIONS).map { j ->
        val t = 2.0 * j / (BARREL_SECTIONS - 1) - 1
        Section(Vec3(BARREL_LENGTH * (t + 1) / 2, 0.0, 0.0), Vec3.Y, Vec3.Z, BARREL_RADIUS - BARREL_WAIST * t * t)
    }

    /** A barrel along x, wider at its middle than at its ends. */
    private fun barrel(): Body = tube(barrelSections())

    /** A spring of two coils about z: its coils pass within a wire's width of each other, as no barrel's sides do. */
    private fun spring(): Body = tube(
        (0..COILS * SECTIONS_A_COIL).map { j ->
            val angle = TWO_PI * j / SECTIONS_A_COIL
            val out = Vec3(cos(angle), sin(angle), 0.0)
            val along = Vec3(-COIL_RADIUS * sin(angle), COIL_RADIUS * cos(angle), PITCH / TWO_PI).normalized()
            Section(out * COIL_RADIUS + Vec3.Z * (PITCH * angle / TWO_PI), out, along cross out, WIRE_RADIUS)
        },
    )

    /** A box over all of [body] up to [SHARE] of its way along [axis], a millimetre clear of it elsewhere. */
    private fun halfOver(body: Body, axis: Vec3): Body {
        val size = body.bounds.max - body.bounds.min
        val kept = (size dot axis) * SHARE + CLEAR
        val reach = size + Vec3(CLEAR, CLEAR, CLEAR) * 2.0 - axis * ((size dot axis) + 2 * CLEAR - kept)
        return box(reach.x, reach.y, reach.z, body.bounds.min - Vec3(CLEAR, CLEAR, CLEAR), "half")
    }

    /** The volume of [body], a sound solid that meshes. */
    private fun sound(body: Body, what: String): Double {
        assertEquals(emptyList(), BodyCheck.findings(body), "the check of $what")
        Tessellator(CHORD).mesh(body).orThrow()
        return MassProperties.of(body).volume
    }

    /** [body] cut in two by [tool]: the part inside it in [inside] faces, the part outside in [outside], the two holding what it did. */
    private fun assertCutInTwo(body: Body, tool: Body, inside: Int, outside: Int, what: String) {
        val (shared, rest) = Booleans.intersect(body, tool).orThrow() to Booleans.subtract(body, tool).orThrow()
        assertEquals(inside to outside, shared.faces.size to rest.faces.size, "the faces of $what, inside and outside")
        assertNear(sound(body, what), sound(shared, "$what inside") + sound(rest, "$what outside"), 1e-7, "the two parts of $what")
    }

    @Test
    fun aBarrelCutAcrossIsTwoBarrels() = barrel().let { assertCutInTwo(it, halfOver(it, Vec3.X), 3, 3, "a barrel cut across") }

    @Test
    fun aBarrelCutAlongItsLengthIsTwoSoundHalves() = barrel().let { assertCutInTwo(it, halfOver(it, Vec3.Y), 4, 4, "a barrel cut along") }

    /**
     * A file's face on a closed surface need not have an edge along the surface's seam. The curve where a plane meets
     * the surface is found in its pieces round, and the two either side of the seam were parted at no point there:
     * neither had two stops, the face across the seam was not cut, and the barrel came back whole or not at all.
     */
    @Test
    fun aBarrelWithNoEdgeOnItsSeamIsCutAcross() = tubeInTwo(barrelSections()).let {
        assertCutInTwo(it, halfOver(it, Vec3.X), 3, 3, "a barrel in two patches cut across")
    }

    @Test
    fun aBarrelWithNoEdgeOnItsSeamIsCutAlong() = tubeInTwo(barrelSections()).let {
        assertCutInTwo(it, halfOver(it, Vec3.Y), 4, 4, "a barrel in two patches cut along")
    }

    /**
     * A plane across a spring's coils cuts its wire four times. Each curve was followed on past the border of the piece of
     * the face it lay on, where the nearest of the surface jumps from one coil to the next and the curve ends in mid air.
     * And a cut that starts on the seam is a ring round the wire that the line of the seam crosses once.
     */
    @Test
    fun aSpringCutAcrossItsCoilsIsItsLengthsOfWire() = spring().let {
        assertCutInTwo(it, halfOver(it, Vec3.X), 6, 9, "a spring cut across")
    }

    private companion object {
        val ROUND = listOf(1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0, -1.0 to 1.0, -1.0 to 0.0, -1.0 to -1.0, 0.0 to -1.0, 1.0 to -1.0, 1.0 to 0.0)
        val ROUND_KNOTS = listOf(0.0, 0.0, 0.0, 0.25, 0.25, 0.5, 0.5, 0.75, 0.75, 1.0, 1.0, 1.0)

        /** The row of the side's control points a quarter of the way round, which the side passes through. */
        const val QUARTER_ROW = 2
        const val BARREL_SECTIONS = 15
        const val BARREL_LENGTH = 55.0
        const val BARREL_RADIUS = 24.6
        const val BARREL_WAIST = 6.0
        const val COILS = 2
        const val SECTIONS_A_COIL = 8
        const val COIL_RADIUS = 10.0
        const val WIRE_RADIUS = 2.0
        const val PITCH = 6.0
        const val SHARE = 0.637
        const val CLEAR = 1.0
        const val CHORD = 0.05
    }
}
