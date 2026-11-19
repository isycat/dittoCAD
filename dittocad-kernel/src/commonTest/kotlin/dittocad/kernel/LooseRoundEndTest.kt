package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Rounds
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.written
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val ROUND = 2.0

/** How far inside its circle a file wrote the round's end at the ball: as far as cut bench cup "solid 15" did its face93|face80 end. */
private const val SAG = 4e-4

/** How much larger a file wrote the round wrong: its edges then lie further off it than [LOOSEST_FIT]. */
private const val WRONG = 1.5e-3

/**
 * A round a file wrote as a B-spline, its end at the ball where it meets two other rounds of its radius a spline that
 * sags a little inside the circle it stands for, as nearly as the file laid it on the faces either side: the round is
 * one with the rounds it meets and the ball, as it would be with its end written as the arc (cut bench cup "solid 15":
 * its corner rounds, the rounds swept over the bend and the rim rounds were each read alone).
 */
class LooseRoundEndTest {
    /** A block with the three edges at its top corner rounded [ROUND], a ball where they meet. */
    private fun block(): Body {
        val block = box(30.0, 20.0, 10.0)
        val corner = block.vertices.maxBy { it.position.x + it.position.y + it.position.z }
        return Blends.fillet(block, block.edges.filter { it.startVertex === corner || it.endVertex === corner }, ROUND, "r").orThrow()
    }

    /** The arc [circle] from [from] to [to] as a rational quadratic, its middle drawn [sag] toward the centre. */
    private fun sagging(circle: Circle, from: Vec3, to: Vec3, sag: Double): BSplineCurve {
        val centre = circle.frame.origin
        val half = acos(((from - centre).normalized() dot (to - centre).normalized()).coerceIn(-1.0, 1.0)) / 2
        val middle = ((from - centre) + (to - centre)).normalized()
        val weight = cos(half)
        // The arc's middle lies weight / (1 + weight) of the way the middle point is drawn.
        val drawn = centre + middle * (circle.radius / weight - sag * (1 + weight) / weight)
        return BSplineCurve(2, listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), listOf(from, drawn, to), listOf(1.0, weight, 1.0))
    }

    /**
     * [body] with its round along x written as a B-spline, its end at the ball a spline sagging [sag] inside its arc,
     * and the round itself written [roundOff] larger than it is.
     */
    private fun asAFileWritesIt(body: Body, sag: Double, roundOff: Double = 0.0): Body {
        val ball = body.faces.single { it.surface is Sphere }
        val round = body.faces.single { abs((it.surface as? Cylinder)?.frame?.z?.x ?: 0.0) > 0.5 }
        val cylinder = round.surface as Cylinder
        val end = round.edges.single { it in ball.edges }
        val curve = sagging(end.curve as Circle, end.startVertex.position, end.endVertex.position, sag)
        val sagged = Edge(curve, 0.0, 1.0, end.startVertex, end.endVertex)
        val along = round.vertices().map { (it.position - cylinder.frame.origin) dot cylinder.frame.z }
        val written = cylinder.copy(radius = cylinder.radius + roundOff)
            .written(round.bounds.center, along.min() - 1.0, along.max() + 1.0, round.forward)
        val swapped = { face: Face ->
            face.loops.map { loop -> Loop(loop.coedges.map { if (it.edge === end) Coedge(sagged, it.forward) else it }) }
        }
        return Body(
            body.faces.map { face ->
                when {
                    face === round -> Face(written, true, swapped(face), face.name)
                    face === ball -> Face(face.surface, face.forward, swapped(face), face.name)
                    else -> face
                }
            },
        )
    }

    private fun Face.vertices() = edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinct()

    @Test
    fun aRoundWhoseEndAFileWroteSaggingInsideItsArcIsOneWithTheRoundsItMeets() {
        val block = block()
        val file = asAFileWritesIt(block, SAG)
        assertTrue(file.fit in SAG / 2..SAG * 2, "the round's end lies off the ball as loosely as the file wrote it: ${file.fit}")
        val rounds = block.faces.filter { it.surface is Cylinder || it.surface is Sphere }.map { it.name }.toSet()
        val found = Rounds.withSwept(file).filter { it.face in rounds }
        assertEquals(rounds - block.faces.single { it.surface is Sphere }.name, found.map { it.face }.toSet(), "every round is a round")
        found.forEach { assertEquals(rounds, it.chain, "${it.face}'s chain") }
    }

    /**
     * An end a file wrote further off its faces than a file is held to is not loose but wrong: it is no arc, however
     * nearly it lies on one, as a seam a file left 1.4e-3 mm off its face is none (cut bench bottle "solid 15.face2"
     * was read as a round of its own radius). Here the end sags as little as before, but the round is written further off its edges.
     */
    @Test
    fun aRoundWhoseEndLiesFurtherOffThanAFileIsHeldToIsReadAlone() {
        val block = block()
        val file = asAFileWritesIt(block, SAG, WRONG)
        assertTrue(file.fit > LOOSEST_FIT, "the round lies further off its end than a file is held to: ${file.fit}")
        val written = block.faces.single { abs((it.surface as? Cylinder)?.frame?.z?.x ?: 0.0) > 0.5 }.name
        val round = Rounds.withSwept(file).firstOrNull { it.face == written }
        assertTrue(round == null || round.chain == setOf(written), "the round is no part of the others' chain: ${round?.chain}")
    }
}
