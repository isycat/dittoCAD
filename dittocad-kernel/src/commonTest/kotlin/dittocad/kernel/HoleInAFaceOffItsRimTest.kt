package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertTrue

/** A flat face with a hole in it, whose outline lies a hair off it, as a file writes one: the hole is told to lie within that outline. */
class HoleInAFaceOffItsRimTest {
    /** The top of a tube [height] high. */
    private fun top(height: Double): Face = Booleans.subtract(
        Solids.cylinder(2.0, height, "tube").orThrow(),
        Solids.cylinder(1.0, 4.0, "bore", Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y)).orThrow(),
    ).orThrow().faces.single { face -> face.edges.all { abs(it.midpoint.z - height) < 1e-9 } }

    /** How far from the tube's axis [loop] runs. */
    private fun reach(loop: Loop): Double = loop.coedges.first().edge.midpoint.let { hypot(it.x, it.y) }

    @Test
    fun aHoleLiesWithinAnOutlineThatLiesJustOffTheFace() {
        val face = top(HEIGHT)
        val outline = top(HEIGHT + OFF).loops.maxBy(::reach)
        val hole = face.loops.minBy(::reach)
        val drawn = Face(face.surface, face.forward, listOf(outline, hole), face.name)
        val found = BodyCheck.findings(Body(listOf(drawn))).map { it.message }
        assertTrue(found.none { "lies outside what the rest" in it }, found.toString())
    }

    private companion object {
        const val HEIGHT = 2.0
        const val OFF = 4e-4
    }
}
