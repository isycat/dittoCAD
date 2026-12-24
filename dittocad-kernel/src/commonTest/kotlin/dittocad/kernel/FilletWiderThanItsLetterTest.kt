package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A fillet wider than the stroke of a raised letter takes the stroke's whole end and meets its far side a micron from
 * where the corner was, nearer than twice as far as the file's loosest corner lies off its edges.
 */
class FilletWiderThanItsLetterTest {
    private val letter: Body = loosened(
        Booleans.union(box(PLATE, PLATE, THICK, Vec3(0.0, 0.0, -THICK), "p"), box(WIDE, LONG, HIGH, Vec3(AT, AT, 0.0), "l")).orThrow(),
    )

    /** [body] with one corner of the face the letter stands on, far from the letter, written [FIT] off the edges that meet there. */
    private fun loosened(body: Body): Body {
        val corner = body.vertices.single { it.position.length < NEAR }
        val off = Vertex(corner.position + Vec3.Z * FIT)
        val held = { vertex: Vertex -> if (vertex === corner) off else vertex }
        val laid = body.edges.filter { it.startVertex === corner || it.endVertex === corner }
            .associateWith { Edge(it.curve, it.start, it.end, held(it.startVertex), held(it.endVertex)) }
        val retraced = { loop: Loop -> Loop(loop.coedges.map { Coedge(laid[it.edge] ?: it.edge, it.forward) }) }
        return Body(body.faces.map { Face(it.surface, it.forward, it.loops.map(retraced), it.name, it.origins) })
    }

    @Test
    fun theRoundEndsOnTheFarSideOfTheStrokeAndNotAtItsCorner() {
        val picked = letter.edges.single { it.midpoint.distanceTo(Vec3(AT + WIDE, AT, HIGH / 2)) < NEAR }
        val filleted = Blends.fillet(letter, listOf(picked), RADIUS, "f").orThrow()
        // The round stands in the place of the stroke's end.
        assertEquals(letter.faces.size, filleted.faces.size)
        val round = filleted.faces.single { it.surface is Cylinder }
        assertTrue(Body(listOf(round)).fit <= Tolerance.DEFAULT.linear, "the round's edges lie ${Body(listOf(round)).fit} off")
        assertTrue(BodyCheck.newFindings(filleted, listOf(letter), Tolerance.DEFAULT).isEmpty())
        assertNear(-taken() * HIGH, MassProperties.of(filleted).volume - MassProperties.of(letter).volume, NEAR)
    }

    /** The section between the stroke's end and the ball's circle, from the stroke's far side to where the ball touches its near one. */
    private fun taken(): Double {
        val under = { x: Double -> (x * sqrt(RADIUS * RADIUS - x * x) + RADIUS * RADIUS * asin(x / RADIUS)) / 2 }
        return RADIUS * WIDE - (under(RADIUS) - under(RADIUS - WIDE))
    }

    private companion object {
        const val PLATE = 20.0
        const val THICK = 4.0
        const val AT = 8.0
        const val WIDE = 0.46515
        const val LONG = 3.5
        const val HIGH = 0.1
        const val RADIUS = 0.5

        /** How far a file's corner may lie off its edges, within a micron. */
        const val FIT = 9e-4
        const val NEAR = 1e-7
    }
}
