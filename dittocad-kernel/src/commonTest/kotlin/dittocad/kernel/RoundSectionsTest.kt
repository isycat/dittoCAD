package dittocad.kernel

import dittocad.kernel.construct.Arc
import dittocad.kernel.construct.Round
import dittocad.kernel.construct.RoundSections
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RoundSectionsTest {
    private val rim = Circle(Frame.WORLD, 5.0)
    private val size = 0.5
    private val old = 0.3
    private val foot = Vertex(rim.point(0.0))
    private val centre = foot.position + Vec3.X * old
    private val wall = Plane(Frame.fromZ(centre - Vec3.Y * old, Vec3.Y))
    private val toe = Vertex(wall.frame.origin)
    private val section = Circle(Frame(centre, -Vec3.X, -Vec3.Y), old)
    private val edge = Edge(section, 0.0, PI / 2, foot, toe)
    private val seam = Edge(rim, 0.0, PI / 2, foot, Vertex(rim.point(PI / 2)))
    private val line = Edge(Line(toe.position, Vec3.Z), 0.0, 1.0, toe, Vertex(toe.position + Vec3.Z))
    private val flat = Face(wall, true, listOf(Loop(listOf(Coedge(line, true)))), FaceName("flat"))
    private val rounds = listOf("left", "right").mapIndexed { i, name ->
        val side = Face(Cylinder(rim.frame, rim.radius), true, listOf(Loop(listOf(Coedge(seam, i == 0)))), FaceName(name))
        val pipe = Pipe(Line(centre, Vec3.Z), old, wall, -PI)
        val patch = Face(pipe, true, listOf(Loop(listOf(Coedge(edge, i == 0)))), FaceName("$name.round"))
        patch to side
    }
    private val chain = rounds.mapTo(LinkedHashSet()) { it.first.name }
    private val asked = rounds.associate { (patch, side) ->
        patch.name to Round(patch.name, setOf(flat.name) to setOf(side.name), Arc(old, PI / 2, true), emptySet(), chain)
    }

    @Test
    fun onlyTheTwoRollingSurfacesAreReadAndBothHaveToFit() {
        val shift = size - old
        val radius = rim.radius + size
        val at = Vec3(sqrt(radius * radius - shift * shift), shift, 0.0)
        val resized = Pipe(Line(at, Vec3.Z), size, wall, -PI)
        for (count in listOf(10, 1000)) {
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 * it), "far$it").faces }
            val body = Body(rounds.flatMap { listOf(it.first, it.second) } + flat + far)
            val sections = RoundSections(body, asked, size, Tolerance.DEFAULT)
            var reads = 0
            val shared = sections.placed {
                reads++
                resized
            }.single()
            assertEquals(2, reads)
            assertNear(at, shared.circle.frame.origin)
            assertNear(0.0, wall.signedDistance(shared.feet.getValue(toe)))
            assertNear(rim.radius, shared.feet.getValue(foot).length)
            assertTrue(sections.placed { if (it === rounds.first().first) resized else it.surface }.isEmpty())
        }
    }
}
