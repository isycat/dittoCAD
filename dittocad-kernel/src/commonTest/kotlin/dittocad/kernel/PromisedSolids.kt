package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.abs
import kotlin.math.hypot

/** Simple solids whose corners, steps and rounds stand for those of real parts, and the sets of edges a user picks on them. */
internal object PromisedSolids {
    private val block = box(40.0, 30.0, 20.0)
    private val stepped = less(block, box(25.0, 50.0, 12.0, Vec3(20.0, -10.0, 10.0), "cut"))
    private val pocketed = less(block, box(24.0, 16.0, 30.0, Vec3(8.0, 7.0, 8.0), "cut"))
    private val bossed = Booleans.union(block, box(14.0, 12.0, 10.0, Vec3(12.0, 9.0, 20.0), "boss")).orThrow()

    val all: Map<String, Body> = linkedMapOf(
        "block" to block,
        "block, uprights 1" to rounded(block, 1.0),
        "block, uprights 3" to rounded(block, 3.0),
        "block, uprights 8" to rounded(block, 8.0),
        "corner cut out" to less(block, box(25.0, 18.0, 40.0, Vec3(15.0, 12.0, -10.0), "cut")),
        "step" to stepped,
        "low step" to less(block, box(25.0, 50.0, 12.0, Vec3(20.0, -10.0, 18.0), "cut")),
        "groove" to less(block, box(5.0, 50.0, 12.0, Vec3(17.0, -10.0, 17.0), "cut")),
        "pocket" to pocketed,
        "pocket, uprights 1" to rounded(pocketed, 1.0) { it.midpoint.x in 7.9..32.1 && it.midpoint.y in 6.9..23.1 },
        "boss" to bossed,
        "post" to Booleans.union(block, cylinder(6.0, 12.0, Frame(Vec3(20.0, 15.0, 18.0), Vec3.X, Vec3.Y), "post")).orThrow(),
        "flatted shaft" to less(cylinder(12.0, 20.0), box(30.0, 40.0, 40.0, Vec3(7.0, -20.0, -10.0), "cut")),
        "stepped shaft" to Booleans.union(cylinder(8.0, 20.0), cylinder(5.0, 40.0)).orThrow(),
    )

    /** Each sharp edge of [body] alone, every two and all of those that meet at a corner, and those round each face, by name. */
    fun picks(body: Body): Map<String, List<Edge>> {
        val sharp = Blends.sharp(body, body.edges)
        val number = body.edges.withIndex().associate { it.value to it.index }
        val sets = LinkedHashSet<Set<Edge>>()
        sharp.forEach { sets += setOf(it) }
        body.vertices.forEach { vertex ->
            val meeting = sharp.filter { vertex === it.startVertex || vertex === it.endVertex }
            meeting.forEachIndexed { i, one -> meeting.drop(i + 1).forEach { sets += setOf(one, it) } }
            sets += meeting.toSet()
        }
        body.faces.forEach { face ->
            sets += face.edges.filter { it in sharp }.toSet()
            face.loops.forEach { loop -> sets += loop.coedges.map { it.edge }.filter { it in sharp }.toSet() }
        }
        return sets.filter { it.isNotEmpty() }.associate { set -> set.map(number::getValue).sorted().joinToString("+") to set.toList() }
    }

    private fun less(body: Body, tool: Body): Body = Booleans.subtract(body, tool).orThrow()

    private fun rounded(body: Body, radius: Double, which: (Edge) -> Boolean = { true }): Body {
        val uprights = body.edges.filter { edge ->
            val run = edge.endVertex.position - edge.startVertex.position
            edge.curve is Line && hypot(run.x, run.y) < 1e-6 && abs(run.z) > 1e-6
        }
        return Blends.fillet(body, uprights.filter(which), radius, "upright").orThrow()
    }
}
