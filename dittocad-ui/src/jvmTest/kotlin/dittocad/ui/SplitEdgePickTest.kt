package dittocad.ui

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepPart
import dittocad.exchange.step.StepSolid
import dittocad.exchange.step.StepSplit
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import dittocad.model.document.BlendFeature
import dittocad.model.document.EdgeReference
import dittocad.model.evaluation.edgeReferenceOn
import dittocad.model.exchange.StepDocuments
import dittocad.viewport.EdgeKey
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An edge a file holds in two pieces (docs/ux-standards.md), in the Fillet and the Chamfer tool: with "Select tangent
 * edges" on, a click on one piece lights, picks and blends both; with it off, that piece alone.
 */
class SplitEdgePickTest {
    /** A nut's top cut by a cone whose circle on it is [touch] out: at [FLAT], the edge of a flat and the cone is in two there. */
    private fun nut(touch: Double = FLAT): Body {
        val corner = FLAT / cos(PI / SIDES)
        val hexagon = (0 until SIDES).map { Vec2(corner * cos(it * 2 * PI / SIDES), corner * sin(it * 2 * PI / SIDES)) }
        val prism = Solids.extrude(Profile.polygon(hexagon), Frame.WORLD, HIGH, "prism").orThrow()
        val slope = tan(PI / SIDES)
        val wide = 2 * corner
        val outline = listOf(Vec2(0.0, -1.0), Vec2(wide, -1.0), Vec2(wide, HIGH - (wide - touch) * slope), Vec2(0.0, HIGH + touch * slope))
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val cone = Solids.revolve(Profile.polygon(outline), Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, 2 * PI, "cone").orThrow()
        return Booleans.intersect(prism, cone).orThrow()
    }

    /** A nut whose top's circle lies inside its flats, its first flat's one edge with the cone drawn in two pieces. */
    private fun drawnInTwo(): Body {
        val whole = nut(FLAT - 1.0)
        val edge = whole.edges.single { whole.onFirstFlat(it) }
        val middle = Vertex(edge.midpoint)
        val at = (edge.start + edge.end) / 2
        val low = Edge(edge.curve, edge.start, at, edge.startVertex, middle)
        val high = Edge(edge.curve, at, edge.end, middle, edge.endVertex)
        val pieces = { use: Coedge ->
            if (use.edge !== edge) {
                listOf(use)
            } else {
                listOf(low, high).map { Coedge(it, use.forward) }.let { if (use.forward) it else it.reversed() }
            }
        }
        val redrawn = { loop: Loop -> Loop(loop.coedges.flatMap(pieces)) }
        return Body(whole.faces.map { Face(it.surface, it.forward, it.loops.map(redrawn), it.name) })
    }

    private fun opened(body: Body): Session {
        val text = StepExport.writeAssembly("part", listOf(StepPart("Part", listOf(StepSolid("part", body)))), "2026-12-23T00:00:00")
        return Session(StepDocuments.partOf(StepSplit.of(text, "part"), "part.step", "part"), "split")
    }

    private fun assertPicks(body: Body) = listOf(Commands.FILLET, Commands.CHAMFER).forEach { tool ->
        val removed = listOf(1, 2).map { pieces ->
            val session = opened(body)
            val (name, volume) = session.evaluation.solids.entries.single().let { it.key.value to it.value.properties.volume }
            val shown = session.view.shown.body(name)!!.body
            val halves = shown.edges.filter { shown.onFirstFlat(it) }
            assertEquals(2, halves.size)
            assertTrue(Workspace(session).runCommand(tool), "$tool opens, waiting for its picks")
            session.view.selectTangentEdges = pieces == 2
            val keys = halves.map { EdgeKey(name, it, shown.facesOn(it).map { face -> face.name }.toSet()) }
            keys.forEach { key ->
                val expected = if (pieces == 2) keys.toSet() else setOf(key)
                assertEquals(expected, session.edgesUnder(key).toSet(), "$tool: what the pointer lights")
            }
            session.view.select(Pick.OnEdge(keys.first()))
            val made = session.part.features.last()
            val blend = made.definition as BlendFeature
            val expected = halves.take(pieces).map { checkNotNull(edgeReferenceOn(shown, it)) }
            assertEquals(expected, blend.edgesNamed, "$tool: what is stored")
            val small = made.copy(definition = blend.copy(size = "0.3 mm"))
            session.change(session.part.copy(features = session.part.features.dropLast(1) + small))
            assertEquals(emptyList(), session.evaluation.problems, "$tool of $pieces")
            val result = session.evaluation.solids.values.single()
            assertEquals(emptyList(), BodyCheck.findings(result, Tolerance.DEFAULT.over(result)), "$tool: a sound blend")
            session.view.enter(null, made.id)
            session.assertSelected(expected)
            volume - result.properties.volume
        }
        assertTrue(removed[0] > 0.0 && removed[1] > removed[0], "$tool: both pieces take away more than one: $removed")
    }

    private fun Session.assertSelected(expected: List<EdgeReference>) {
        view.peeking = true
        val under = view.shown.bodies.single()
        fun work(count: Int): Long {
            val others = List(count) { SceneBody("other$it", under.body, under.mesh, under.color) }
            val pickables = Pickables(Scene(others + under))
            val selected = underToolEdges(pickables)
            assertTrue(selected.all { it.body == under.id && pickables.drawn(it) != null })
            assertEquals(expected.toSet(), selected.map { pickedEdgeReference(it) }.toSet(), "lit after picking")
            return pickables.work.count
        }
        assertEquals(work(10), work(1000))
    }

    /** Whether [edge] is where the nut's first flat meets the cone, or a piece of it. */
    private fun Body.onFirstFlat(edge: Edge): Boolean = facesOn(edge).let { on ->
        on.any { it.surface is Cone } && on.any { it.normalAt(edge.midpoint).distanceTo(FIRST) < NEAR }
    }

    @Test
    fun anEdgeTheTopTouchesIsPickedWhole() = assertPicks(nut())

    @Test
    fun anEdgeDrawnInTwoBetweenTheSameFacesIsPickedWhole() = assertPicks(drawnInTwo())

    private companion object {
        const val SIDES = 6
        const val FLAT = 6.5
        const val HIGH = 6.5
        const val NEAR = 1e-9

        /** Which way the nut's first flat faces. */
        val FIRST = Vec3(cos(PI / SIDES), sin(PI / SIDES), 0.0)
    }
}
