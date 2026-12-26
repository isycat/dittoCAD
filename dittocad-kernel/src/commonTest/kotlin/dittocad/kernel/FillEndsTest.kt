package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.FaceSlabs
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals

/** A lever with rounded lower rails leans out of a round boss: the seams of its rounds are not square to the corners beside the boss. */
class FillEndsTest {
    private val fit = Tolerance.DEFAULT
    private val wall = 0.5
    private val radius = 5.0
    private val tall = 12.0
    private val reach = 8.0
    private val half = 3.0
    private val height = 4.0
    private val round = 1.0
    private val lean = 0.1
    private val ahead = Vec3(cos(lean), 0.0, sin(lean))
    private val up = Vec3(-sin(lean), 0.0, cos(lean))
    private val foot = sqrt(radius * radius - half * half)
    private val part = lever()

    private fun lever(): Body {
        val corner = up * (-height / 2) - Vec3.Y * half
        val tab = Solids.box(Vec3(reach, 2 * half, height), "tab", Frame(corner, ahead, Vec3.Y), fit).orThrow()
        val rails = tab.edges.filter { edge ->
            abs((edge.endVertex.position - edge.startVertex.position) dot ahead) > half && (edge.midpoint dot up) < 0.0
        }
        val rounded = Blends.fillet(tab, rails, round, "rim").orThrow()
        return Booleans.union(cylinder(radius, tall, Frame(Vec3.Z * (-tall / 2), Vec3.X, Vec3.Y)), rounded).orThrow()
    }

    /** The section of the corner's fill across the edge: the two walls' feet, where they meet, and that point's mirror past the edge. */
    private fun section(): List<Vec2> {
        val r = radius - wall
        val y = half - wall
        val meet = Vec2(sqrt(r * r - y * y), y)
        val from = atan2(half, foot)
        val steps = 1000
        val arc = (0..steps).map { from + (atan2(meet.y, meet.x) - from) * it / steps }.map { Vec2(r * cos(it), r * sin(it)) }
        return arc + Vec2(foot, y) + Vec2(2 * foot - meet.x, 2 * half - meet.y)
    }

    @Test
    fun theFillEndsOnThePlaneTheWallsOfTheRoundBeginOn() {
        val corners = section()
        val crosses = corners.zip(corners.drop(1) + corners.first()) { a, b -> (a cross b) to (a.x + b.x) }
        val area = crosses.sumOf { it.first } / 2
        val moment = crosses.sumOf { (cross, sum) -> cross * sum } / 6
        val length = (height - round) / cos(lean)
        val volume = abs(area * length - (moment - area * foot) * tan(lean))
        val slabs = FaceSlabs(wall, fit)
        val joins = part.faces.filter { it.surface is Cylinder && it.bounds.size.z > height + round }.flatMap { boss ->
            slabs.cylinderJoins(boss) { edge -> part.facesOn(edge).singleOrNull { it !== boss } }
        }
        assertEquals(2, joins.size)
        joins.forEach { assertNear(volume, checkedProperties(it).volume, 1e-6) }
    }
}
