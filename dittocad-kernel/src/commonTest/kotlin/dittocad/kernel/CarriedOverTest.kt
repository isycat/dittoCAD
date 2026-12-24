package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.CarriedOver
import dittocad.kernel.construct.EdgeRuns
import dittocad.kernel.construct.FaceOffsets
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The fillet at the foot of a rib that leans over halfway up, two pieces that meet in a ridge, and a face over the ridge taken off again. */
class CarriedOverTest {
    private val footed: Body = run {
        val along = { y: Double -> Frame(Vec3(0.0, y, 0.0), Vec3.X, Vec3.Z) }
        val plate = listOf(Vec2(-WIDE, -HIGH), Vec2(WIDE, -HIGH), Vec2(WIDE, HIGH), Vec2(-WIDE, HIGH))
        val side = listOf(Vec2(-HIGH, -HIGH), Vec2(0.0, -HIGH), Vec2(0.0, 0.0), Vec2(-HIGH * LEAN, HIGH), Vec2(-HIGH, HIGH))
        val wall = Solids.extrude(Profile.polygon(plate), along(0.0), THICK, "wall").orThrow()
        val rib = Solids.extrude(Profile.polygon(side), along(HIGH), HIGH + THICK / 2, "rib").orThrow()
        val sharp = Booleans.union(wall, rib).orThrow()
        val foot = sharp.edges.filter { edge ->
            val (x, y, z) = edge.midpoint
            abs(y) < NEAR && abs(x) < HIGH / 2 && abs(abs(z) - HIGH / 2) < NEAR
        }
        Blends.fillet(sharp, foot, RADIUS, "foot").orThrow()
    }
    private val lower = footed.faces.single { it.surface is Cylinder && it.bounds.center.z < 0.0 }
    private val upper = footed.faces.single { it.surface is Cylinder && it.bounds.center.z > 0.0 }
    private val ridge = footed.edges.single { edge -> footed.facesOn(edge).toSet() == setOf(lower, upper) }

    /** The round on the ridge, with no radius left: one of the two fillets runs on over its place to the other, as before it was put on. */
    @Test
    fun aRoundOnTheRidgeOfTwoFilletsComesOff() {
        val body = Blends.fillet(footed, listOf(ridge), RIDGE, "ridge").orThrow()
        val round = body.faces.single { it.name.value.startsWith("ridge") }
        restored(CarriedOver(body, round, Tolerance.DEFAULT).closed().first(), body)
        restored(FaceOffsets.offset(body, round.name, -RIDGE).orThrow(), body)
    }

    /**
     * A piece between the two that reaches along the wall as well: the edge of the lower fillet with the wall only
     * touches the upper one, and ends where the upper one's own edge with the wall, run on, crosses it.
     */
    @Test
    fun aFilletRunsOnAlongTheWallToTheNext() {
        val body = parted()
        val piece = body.faces.single { it.name == PIECE }
        val made = CarriedOver(body, piece, Tolerance.DEFAULT).closed().toList()
        assertTrue(made.isNotEmpty())
        made.forEach { restored(it, body) }
    }

    private fun restored(made: Body, from: Body) {
        assertEquals(footed.faces.size, made.faces.size)
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(from), Tolerance.DEFAULT))
        assertEquals(footed.properties.volume, made.properties.volume, 1e-9)
    }

    /** The two fillets each cut off short of the ridge, square to themselves, and a piece laid between them, whatever its shape inside its rim. */
    private fun parted(): Body {
        val ran = LinkedHashMap<Edge, Edge>()
        val added = LinkedHashMap<Face, MutableList<Edge>>()
        val rim = ArrayList<Edge>()
        val runs = EdgeRuns(footed, Tolerance.DEFAULT)
        fun add(edge: Edge, vararg faces: Face) {
            rim += edge
            faces.forEach { added.getOrPut(it) { ArrayList() } += edge }
        }
        fun straight(from: Vertex, to: Vertex): Edge {
            val run = to.position - from.position
            return Edge(Line(from.position, run.normalized()), 0.0, run.length, from, to)
        }
        val ends = listOf(lower, upper).associateWith { fillet ->
            val axis = (fillet.surface as Cylinder).frame
            val rails = fillet.edges.filter { it.curve is Line }
            listOf(ridge.startVertex, ridge.endVertex).associateWith { corner ->
                val rail = rails.single { it.startVertex === corner || it.endVertex === corner }
                val other = if (rail.startVertex === corner) rail.endVertex else rail.startVertex
                // Both rails cut in one plane square to the axis, so that a circle ends the fillet there.
                val height = (other.position - axis.origin) dot axis.z
                val middle = (ridge.midpoint - axis.origin) dot axis.z
                val at = if (height > middle) middle + SHORT else middle - SHORT
                val on = other.position + axis.z * (at - height)
                Vertex(on).also { cut -> ran[rail] = runs.ended(rail, corner, cut)!! } to rail
            }
        }
        val heel = listOf(ridge.startVertex, ridge.endVertex).single { it.position.y > NEAR }
        val toe = listOf(ridge.startVertex, ridge.endVertex).single { it !== heel }
        listOf(lower, upper).forEach { fillet ->
            val cylinder = fillet.surface as Cylinder
            val (a, b) = ends.getValue(fillet).getValue(heel).first to ends.getValue(fillet).getValue(toe).first
            val centre = cylinder.frame.origin + cylinder.frame.z * ((a.position - cylinder.frame.origin) dot cylinder.frame.z)
            val x = (a.position - centre).normalized()
            val y = (b.position - centre).normalized()
            val arc = Circle(Frame(centre, x, y), cylinder.radius)
            add(Edge(arc, 0.0, arc.parameter(b.position), a, b), fillet)
            val beside = footed.facesOn(ends.getValue(fillet).getValue(heel).second).single { it !== fillet }
            add(straight(a, heel), beside)
        }
        val wall = footed.facesOn(ends.getValue(lower).getValue(toe).second).single { it !== lower }
        add(straight(ends.getValue(lower).getValue(toe).first, ends.getValue(upper).getValue(toe).first), wall)
        val kept = footed.faces.map { face ->
            val spare = added[face].orEmpty().toMutableList()
            face.withLoops(
                face.loops.map { loop ->
                    val uses = loop.coedges.filter { it.edge !== ridge }.map { Coedge(ran[it.edge] ?: it.edge, it.forward) }
                    runs.joined(uses, spare)!!
                },
            )
        }
        val outline = runs.joined(listOf(Coedge(rim.first(), true)), rim.drop(1).toMutableList())!!
        val across = Plane(Frame.fromZ(ridge.midpoint, Vec3(1.0, 1.0, 0.0) / sqrt(2.0)))
        return Body(kept + Face(across, true, listOf(outline), PIECE, setOf(PIECE)))
    }

    private companion object {
        const val WIDE = 20.0
        const val HIGH = 10.0
        const val THICK = 5.0
        const val LEAN = 0.35
        const val RADIUS = 1.0
        const val RIDGE = 0.2
        const val SHORT = 0.5
        const val NEAR = 1e-9
        val PIECE = FaceName("piece")
    }
}
