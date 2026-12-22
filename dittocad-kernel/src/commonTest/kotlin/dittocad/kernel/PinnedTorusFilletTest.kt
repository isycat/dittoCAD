package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A flat wall meeting a concave torus root fillet whose minor radius matches the requested fillet radius: the rolling
 * ball is pinned to the torus's centre circle and touches the wall plane at a single apex vertex ([Pinned]). Tested
 * both as a single unchained edge (eased out along the flat continuation and capped across the smooth cylinder
 * transition) and chained smoothly onto its neighbouring edges.
 */
class PinnedTorusFilletTest {
    private val wallAcrossTorus: Body = run {
        val plate = box(PLATE, PLATE, BASE, at = Vec3(-PLATE / 2.0, -PLATE / 2.0, 0.0), name = "plate")
        val boss = cylinder(BOSS, HEIGHT, Frame.WORLD.copy(origin = Vec3(0.0, 0.0, BASE)), name = "boss")
        val joined = Booleans.union(plate, boss).orThrow()
        val root = joined.edges.single { it.curve is Circle && abs(it.midpoint.z - BASE) < NEAR }
        val filleted = Blends.fillet(joined, listOf(root), TORUS_MINOR, "root").orThrow()
        val wall = Solids.box(
            Vec3(PLATE / 2.0 - WALL_X, PLATE, HEIGHT),
            "wall",
            Frame.WORLD.copy(origin = Vec3(WALL_X, -PLATE / 2.0, BASE)),
        ).orThrow()
        Booleans.union(filleted, wall).orThrow()
    }

    private fun torusWallEdge(body: Body): Edge = crossings(body).first()

    private fun crossings(body: Body): List<Edge> = body.edges.filter { edge ->
        val faces = body.facesOf[edge].orEmpty()
        faces.size == 2 && faces.any { it.surface is Torus } && faces.any { it.surface is Plane } &&
            (faces[0].normalAtMiddleOf(edge) dot faces[1].normalAtMiddleOf(edge)) < 1.0 - NEAR
    }

    @Test
    fun bothCrossingsOfTheWallGiveMirrorFillets() {
        val crossings = crossings(wallAcrossTorus)
        assertEquals(2, crossings.size)
        val volumes = crossings.map { edge ->
            val made = Blends.fillet(wallAcrossTorus, listOf(edge), TORUS_MINOR, "pinned", chain = false).orThrow()
            val centre = made.faces.mapNotNull { it.surface as? Sphere }.single().frame.origin
            assertNear(WALL_X - TORUS_MINOR, centre.x)
            assertTrue(centre.y * edge.midpoint.y > 0.0)
            assertNear(BOSS + TORUS_MINOR, Vec3(centre.x, centre.y, 0.0).length)
            assertTrue(shallowEdges(made) <= shallowEdges(wallAcrossTorus))
            checkedProperties(made).volume
        }
        assertNear(volumes.first(), volumes.last(), NEAR)
    }

    @Test
    fun singleEdgeAtTorusMinorRadiusBuildsSoundFilletWithNoNewCreases() {
        val edge = torusWallEdge(wallAcrossTorus)
        val made = Blends.fillet(wallAcrossTorus, listOf(edge), TORUS_MINOR, "pinned", chain = false).orThrow()
        val dv = checkedProperties(made).volume - checkedProperties(wallAcrossTorus).volume
        assertTrue(dv > 0.0, "concave pinned torus fillet adds material, got dv=$dv")
        assertTrue(made.faces.any { (it.surface as? Sphere)?.radius?.let { r -> abs(r - TORUS_MINOR) < NEAR } == true })
        assertTrue(shallowEdges(made) <= shallowEdges(wallAcrossTorus), "no new shallow creases")
    }

    @Test
    fun chainedFilletAtTorusMinorRadiusGrowsMonotonicallyWithSphericalPatch() {
        val edge = torusWallEdge(wallAcrossTorus)
        val base = checkedProperties(wallAcrossTorus).volume
        val smaller = checkedProperties(Blends.fillet(wallAcrossTorus, listOf(edge), SMALLER, "s", chain = true).orThrow()).volume
        val made = Blends.fillet(wallAcrossTorus, listOf(edge), TORUS_MINOR, "pinned", chain = true).orThrow()
        val at = checkedProperties(made).volume
        assertTrue(smaller > base && at > smaller, "volume grows with radius: base=$base smaller=$smaller at=$at")
        assertTrue(made.faces.any { (it.surface as? Sphere)?.radius?.let { r -> abs(r - TORUS_MINOR) < NEAR } == true })
        assertTrue(shallowEdges(made) <= shallowEdges(wallAcrossTorus), "no new shallow creases")
    }

    @Test
    fun radiusLargerThanTorusMinorIsRefused() {
        val edge = torusWallEdge(wallAcrossTorus)
        assertIs<Outcome.Failed>(Blends.fillet(wallAcrossTorus, listOf(edge), TORUS_MINOR + OVER, "over", chain = false))
    }

    private fun shallowEdges(body: Body): Int = body.edges.count { edge ->
        val faces = body.facesOf[edge].orEmpty()
        faces.size == 2 && (faces[0].normalAtMiddleOf(edge) dot faces[1].normalAtMiddleOf(edge)).let { dot ->
            val deg = acos(dot.coerceIn(-1.0, 1.0)) * 180.0 / PI
            deg in MIN_CREASE..MAX_CREASE
        }
    }

    private companion object {
        const val PLATE = 40.0
        const val BASE = 4.0
        const val BOSS = 8.0
        const val HEIGHT = 10.0
        const val TORUS_MINOR = 2.0
        const val SMALLER = 1.0
        const val WALL_X = 6.0
        const val OVER = 0.5
        const val NEAR = 1e-4
        const val MIN_CREASE = 0.5
        const val MAX_CREASE = 10.0
    }
}
