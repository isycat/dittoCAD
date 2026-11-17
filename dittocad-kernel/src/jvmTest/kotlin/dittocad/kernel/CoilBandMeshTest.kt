package dittocad.kernel

import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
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
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A band round a spring's wire, bounded by a ring at each end, meshes. The RC buggy's spring (fifteen turns of wire,
 * "Lengéscsillapító rugó", face6), once a pocket was cut into its end, was such a band, and its mesh was refused after
 * 49,948 points: the cut that opens the band ran along the wire round the coil fifteen times and was taken for straight
 * at two pieces, whose middles fall back on the wire a whole number of turns on.
 */
class CoilBandMeshTest {
    private val read = checkNotNull(javaClass.getResource("rc-spring-coil-cut.txt")).readText().lines().filter { it.isNotBlank() }
    private fun point(text: String) = text.split(',').map(String::toDouble).let { (x, y, z) -> Vec3(x, y, z) }
    private fun numbers(tag: String) = read.first { it.startsWith("$tag ") }.substringAfter(' ').split(' ').map(String::toDouble)

    private val band: Face = run {
        val said = read.first { it.startsWith("surface ") }.split(' ')
        val surface = BSplineSurface(
            said[1].toInt(),
            said[2].toInt(),
            numbers("knotsU"),
            numbers("knotsV"),
            read.filter { it.startsWith("row ") }.map { row -> row.substringAfter(' ').split(' ').map(::point) },
        )
        val vertices = HashMap<Vec3, Vertex>()
        val at = { text: String -> point(text).let { p -> vertices.getOrPut(p) { Vertex(p) } } }
        val edges = read.filter { it.startsWith("edge ") }.map { line ->
            val words = line.split(' ')
            val curve = when (words[5]) {
                "circle" -> Circle(Frame(point(words[6]), point(words[7]), point(words[8])), words[9].toDouble())
                else -> BSplineCurve(words[6].toInt(), words[7].split(';').map(String::toDouble), words[8].split(';').map(::point))
            }
            Edge(curve, words[1].toDouble(), words[2].toDouble(), at(words[3]), at(words[4]))
        }
        val loops = read.filter { it.startsWith("loop ") }.map { line ->
            Loop(
                line.substringAfter(' ').split(' ').map {
                    it.split(':').let { (index, way) -> Coedge(edges[index.toInt()], way.toBoolean()) }
                },
            )
        }
        Face(surface, said[4].toBoolean(), loops, FaceName("face6"))
    }

    @Test
    fun aBandRoundACoiledWireMeshes() {
        val mesh = Tessellator(CHORD).mesh(Body(listOf(band)))
        assertTrue(mesh is Outcome.Done, "meshed: ${(mesh as? Outcome.Failed)?.failure?.message}")
    }

    private companion object {
        const val CHORD = 0.02
    }
}
