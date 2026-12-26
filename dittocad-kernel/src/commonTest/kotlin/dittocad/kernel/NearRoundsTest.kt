package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.FillRim
import dittocad.kernel.construct.NearRounds
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.SmoothFill
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val SIZE = 12.0
private const val RADIUS = 2.0

/** How far the two parabolas a quarter turn of [RADIUS] is drawn with lie off it, half way along each. */
private val OFF = RADIUS * ((cos(PI / 8) + 1.0 / cos(PI / 8)) / 2.0 - 1.0)
private const val ASKED = 0.02

/** Rounded edges a file holds as free-form faces a few microns off a fillet: found, and made exactly the fillets they stand for. */
class NearRoundsTest {
    /** [edge], an arc, as two parabolas that touch it at its ends and its middle: as a file draws it freely. */
    private fun drawn(edge: Edge): BSplineCurve {
        val (from, to) = edge.start to edge.end
        val points = (0..4).map { i ->
            val at = from + (to - from) * i / 4
            val centre = (edge.curve as Circle).frame.origin
            val out = edge.curve.point(at) - centre
            centre + if (i % 2 == 0) out else out / cos((to - from) / 4)
        }
        return BSplineCurve(2, listOf(0.0, 0.0, 0.0, 1.0, 1.0, 2.0, 2.0, 2.0), points)
    }

    /** [body] with its arcs drawn freely, its fillets run along those and the ball where they meet filled between them. */
    private fun loosened(body: Body): Body {
        val edges = body.edges.associateWith { edge ->
            if (edge.curve is Circle) drawn(edge).let { Edge(it, it.from, it.to, edge.startVertex, edge.endVertex) } else edge
        }
        val loops = { face: Face -> face.loops.map { loop -> Loop(loop.coedges.map { Coedge(edges.getValue(it.edge), it.forward) }) } }
        val flat = body.faces.associateWith { face ->
            when (face.surface) {
                is Cylinder -> {
                    val (one, other) = face.edges.filter { it.curve is Circle }.map { (edges.getValue(it).curve as BSplineCurve) }
                    val shift = other.points.minBy { (it - one.points.first()) dot (it - one.points.first()) } - one.points.first()
                    val surface = BSplineSurface(2, 1, one.knots, listOf(0.0, 0.0, 1.0, 1.0), one.points.map { listOf(it, it + shift) })
                    val at = face.edges.first().midpoint
                    Face(surface, (surface.normal(surface.parameters(at)) dot face.normalAt(at)) > 0.0, loops(face), face.name)
                }
                else -> Face(face.surface, face.forward, loops(face), face.name)
            }
        }
        val faces = body.faces.map { face ->
            if (face.surface !is Sphere) return@map flat.getValue(face)
            val rims = flat.getValue(face).loops.single().coedges.zip(face.loops.single().coedges).map { (use, was) ->
                val beyond = flat.getValue(body.facesOn(was.edge).single { it !== face })
                FillRim(use.edge.curve, use.startParameter to use.endParameter, normal = beyond::normalAt)
            }
            Face(assertNotNull(SmoothFill(rims, Tolerance.DEFAULT.linear).surface), true, loops(face), face.name)
        }
        return Body(faces)
    }

    private fun rounded(count: Int): Body = box(SIZE, SIZE, SIZE, Vec3.ZERO, "block").let { block ->
        val corner = Vec3(SIZE, SIZE, SIZE)
        val edges = block.edges.filter { edge -> listOf(edge.startVertex, edge.endVertex).any { it.position.distanceTo(corner) < 1e-9 } }
        Blends.fillet(block, edges.take(count), RADIUS, "round").orThrow()
    }

    @Test
    fun aRoundedEdgeAFewMicronsOffIsFoundAndMadeTheFilletItStandsFor() {
        val exact = rounded(1)
        val file = loosened(exact)
        assertTrue(Rounds.withSwept(file).isEmpty(), "as the file has it, it is no fillet")
        val near = NearRounds.of(file, ASKED).single()
        assertEquals(RADIUS, near.radius, "the radius it was drawn with")
        assertNear(OFF, near.off, OFF / 100, "how far off it lies")
        assertTrue(NearRounds.of(file, OFF / 2).isEmpty(), "nor is it one within less")
        val made = NearRounds.exact(file, listOf(near))
        assertEquals(listOf(near), made.made)
        assertEquals(near.face, Rounds.of(made.body).single().face)
        assertNear(checkedProperties(exact).volume, checkedProperties(made.body).volume, 1e-9, "its volume")
    }

    /** Three such edges into one corner, which a file fills with a three-sided patch: all are made at once, the patch with them. */
    @Test
    fun roundedEdgesThatShareACornerAreMadeTogether() {
        val exact = rounded(3)
        val file = loosened(exact)
        val near = NearRounds.of(file, ASKED)
        assertEquals(3, near.size)
        val made = NearRounds.exact(file, near)
        assertEquals(near.toSet(), made.made.toSet())
        assertEquals(near.map { it.face }.toSet(), Rounds.of(made.body).filter { abs(it.radius - RADIUS) < 1e-9 }.map { it.face }.toSet())
        assertEquals(emptyList(), BodyCheck.newFindings(made.body, listOf(file), Tolerance.DEFAULT))
        assertNear(checkedProperties(exact).volume, made.body.properties.volume, 1e-2, "its volume")
        // The patch comes to a point; it is drawn as closely as it is asked to be, coarse or fine.
        listOf(0.1, 0.03, 0.01, 0.003).forEach { chord -> Tessellator(chord).mesh(made.body).orThrow() }
    }

    /** The round of a letter's outline turns further round than it runs along: it is no edge rounded. */
    @Test
    fun theOutlineOfAThinLetterIsNoRoundedEdge() {
        val outline = { deep: Double ->
            val step = RADIUS / cos(PI / 8)
            val at = { i: Int -> (i * PI / 8).let { Vec2(RADIUS, RADIUS) - Vec2(cos(it), sin(it)) * (if (i % 2 == 0) RADIUS else step) } }
            val curve =
                BSplineCurve(2, listOf(0.0, 0.0, 0.0, 1.0, 1.0, 2.0, 2.0, 2.0), (0..4).map { at(it).let { p -> Vec3(p.x, p.y, 0.0) } })
            val path = listOf(
                Segment.CurveTo(Vec2(RADIUS, 0.0), curve),
                Segment.LineTo(Vec2(SIZE, 0.0)),
                Segment.LineTo(Vec2(SIZE, SIZE)),
                Segment.LineTo(Vec2(0.0, SIZE)),
                Segment.LineTo(Vec2(0.0, RADIUS)),
            )
            Solids.extrude(Profile(ProfileLoop.Path(Vec2(0.0, RADIUS), path)), Frame.WORLD, deep, "bar").orThrow()
        }
        assertEquals(1, NearRounds.of(outline(RADIUS * PI), ASKED).size, "along a long edge")
        assertTrue(NearRounds.of(outline(RADIUS), ASKED).isEmpty(), "round a thin letter")
    }
}
