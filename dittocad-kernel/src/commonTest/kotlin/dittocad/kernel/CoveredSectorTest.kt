package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.boundedArea
import dittocad.kernel.construct.CoveredSector
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.creasesSince
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CoveredSectorTest {
    private val radius = 0.3
    private val wall = 0.5
    private val length = 19.0
    private val fit = Tolerance.DEFAULT
    private val part = rounded()
    private val pick = part.faces.first { face ->
        val cylinder = face.surface as? Cylinder
        cylinder != null && (cylinder.frame.z cross Vec3.X).length <= fit.angular
    }

    private fun rounded(): Body {
        val corner = 1.0
        val block = box(length + 2 * corner, 8.0, 4.0)
        val uprights = block.edges.filter { it.startVertex.position.z != it.endVertex.position.z }
        val rounded = Blends.fillet(block, uprights, corner, "corner").orThrow()
        val rim = assertNotNull(rounded.faceNamed(FaceName("box.top"))).edges
        return Blends.fillet(rounded, rim, radius, "rim").orThrow()
    }

    @Test
    fun aCoveredStripBetweenTurnsOpensDownToItsAxis() {
        val made = Shells.shell(part, wall, setOf(pick.name), "shell").orThrow()
        val cap = PI * radius * radius / 4
        val added = made.faces.filterNot { it in part.faces }
        assertEquals(4, added.size)
        assertTrue(added.all { it.surface is Plane })
        assertEquals(part.faces.size + 3, made.faces.size)
        assertEquals(part.edges.size + 5, made.edges.size)
        assertNull(made.faceNamed(pick.name))
        assertTrue(made.creasesSince(part).isEmpty())
        val areas = added.map { it.boundedArea() }.sorted()
        val expected = listOf(cap, cap, length * radius, length * radius)
        expected.zip(areas).forEach { (target, actual) -> assertNear(target, actual) }
        assertNear(length * cap, checkedProperties(part).volume - checkedProperties(made).volume)
        val arcs = pick.edges.filter { it.curve is Circle }
        val centre = arcs.map { (it.curve as Circle).frame.origin }.reduce(Vec3::plus) * 0.5
        val outside = (arcs.first().midpoint + arcs.last().midpoint) * 0.5
        val inside = (centre + outside) * 0.5
        assertEquals(Containment.INSIDE, part.locate(inside, fit))
        assertEquals(Containment.OUTSIDE, made.locate(inside, fit))
        assertEquals(Containment.BOUNDARY, made.locate(centre, fit))
    }

    @Test
    fun theSectorDoesNotReplaceAnOpeningWhoseRoundSurvives() {
        val opening = CoveredSector(part, fit)
        assertNull(opening.cut(pick, radius / 2, "shell"))
        assertNull(opening.cut(pick, radius, "shell"))
    }

    @Test
    fun aVoidInsideTheSectorCannotRemainAsAFloatingShell() {
        val arcs = pick.edges.filter { it.curve is Circle }
        val point = arcs.map { ((it.curve as Circle).frame.origin + it.midpoint) * 0.5 }.reduce(Vec3::plus) * 0.5
        val sphere = Sphere(Frame.WORLD.copy(origin = point), radius / 4)
        val void = Face(sphere, false, emptyList(), FaceName("void"))
        val body = Body(part.faces + void)
        assertNull(CoveredSector(body, fit).cut(pick, wall, "shell"))
    }

    @Test
    fun onlyFourIncidentFacesAreAskedOnEitherBody() {
        for (size in listOf(10, 1000)) {
            val others = (1..size).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (30.0 + it * 2.0), "box$it").faces }
            val group = Body(part.faces + others)
            var seen = 0
            val opening = CoveredSector(group, fit) { group.facesOn(it).also { seen++ } }
            val made = assertNotNull(opening.cut(pick, wall, "shell"))
            assertEquals(4, seen)
            assertEquals(group.faces.size + 3, made.faces.size)
            assertTrue(others.all { made.faceNamed(it.name) === it })
        }
    }
}
