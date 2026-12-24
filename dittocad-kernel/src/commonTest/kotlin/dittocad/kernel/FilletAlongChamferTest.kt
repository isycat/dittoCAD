package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertTrue

/** A chamfer round a bore's mouth in a shaft is no plane or cone, and the edges beside it can still be filleted. */
class FilletAlongChamferTest {
    @Test
    fun aFilletRollsAlongAChamferOnACurvedEdge() {
        val shaft = Solids.cylinder(10.0, 20.0, "shaft", Frame.fromZ(Vec3(0.0, 0.0, -10.0), Vec3.Z)).orThrow()
        val bore = Solids.cylinder(3.0, 12.0, "bore", Frame.fromZ(Vec3.ZERO, Vec3.X)).orThrow()
        val drilled = Booleans.subtract(shaft, bore).orThrow()
        val mouth = drilled.edges.filter { edge ->
            val beside = drilled.facesOn(edge).mapNotNull { (it.surface as? Cylinder)?.radius }.toSet()
            beside == setOf(3.0, 10.0)
        }
        val bevelled = Blends.chamfer(drilled, mouth, 1.0, "bevel").orThrow()
        val bevel = bevelled.faces.single { it.surface is Ruled }
        val rim = bevel.edges.filter { edge -> bevelled.facesOn(edge).any { (it.surface as? Cylinder)?.radius == 10.0 } }
        val rounded = Blends.fillet(bevelled, rim, 0.3, "round").orThrow()
        assertTrue(BodyCheck.findings(rounded).isEmpty())
        val made = rounded.faces.filter { face -> bevelled.faces.none { it.name == face.name } }
        assertTrue(made.isNotEmpty())
        // The ball touches the bevel and the shaft all along, so the round runs smoothly into both.
        val along = made.flatMap { face -> face.edges.flatMap { edge -> rounded.facesOn(edge).map { Triple(face, edge, it) } } }
        for ((face, edge, beside) in along) {
            val points = listOf(0.1, 0.5, 0.9).map { edge.curve.point(edge.start + (edge.end - edge.start) * it) }
            points.forEach { at ->
                assertTrue(face.normalAt(at).distanceTo(beside.normalAt(at)) < 1e-4, "$at between ${face.name} and ${beside.name}")
            }
        }
    }
}
