package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** A round edge runs into the rounded foot of a boss that stands over it: deleted, the foot's rounds beside it meet in a mitre. */
class RoundsMeetingPastADeletedOneTest {
    @Test
    fun theFootsRoundsRunOnUntilTheyMeet() {
        val picked = bored.faces.single { (it.surface as? Cylinder)?.radius == EASED }
        val made = Heals.deleteFaces(bored, setOf(picked.name)).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(made), "a sound solid")
        assertEquals(bored.faces.size - 2, made.faces.size, "the round and the patch rolled over it are gone")
        val torus = assertNotNull(made.faces.singleOrNull { it.surface is Torus }, "the round on the top")
        val upright = assertNotNull(made.faces.singleOrNull(::uprightRound), "the round on the front")
        assertEquals(1, (torus.edges.toSet() intersect upright.edges.toSet()).size, "the two rounds meet in one edge")
        val hole = rounded.properties.volume - bored.properties.volume
        assertNear(sharpVolume() - hole, made.properties.volume, what = "the part built without the round:")
    }

    private fun uprightRound(face: Face): Boolean = (face.surface as? Cylinder)?.let { it.radius == ROUND } == true

    private val rounded: Body = run {
        val plate = Solids.box(Vec3(LENGTH, DEPTH, WIDTH), "plate", Frame(Vec3(0.0, -DEPTH, FRONT - WIDTH), Vec3.X, Vec3.Y)).orThrow()
        val post = Solids.cylinder(BOSS, DEPTH + HEIGHT, "boss", Frame(Vec3(0.0, -DEPTH, 0.0), Vec3.Z, Vec3.X)).orThrow()
        val half = Solids.box(Vec3(LENGTH, DEPTH + HEIGHT, 2 * WIDTH), "half", Frame(Vec3(0.0, -DEPTH, -WIDTH), Vec3.X, Vec3.Y)).orThrow()
        val part = Booleans.intersect(Booleans.union(plate, post).orThrow(), half).orThrow()
        val edge = part.edges.single { it.curve is Line && hypot(it.midpoint.y, it.midpoint.z - FRONT) < NEAR }
        val eased = Blends.fillet(part, listOf(edge), EASED, "edge").orThrow()
        val foot = eased.edges.filter { it.onBoss() && it.midpoint.y in -DEPTH + NEAR..HEIGHT - NEAR && it.midpoint.x > NEAR }
        Blends.fillet(eased, foot, ROUND, "foot").orThrow()
    }

    /** A hole through the round on the top, so that a round laid back anew would not be the one that was there. */
    private val bored: Body = run {
        val into = Vec3(-1.0, -1.0, 0.0).normalized()
        val on = Vec3(BOSS + ROUND, ROUND, 0.0) + into * ROUND
        val drill = Solids.cylinder(HOLE, 2 * ROUND, "hole", Frame.fromZ(on - into * ROUND, into)).orThrow()
        Booleans.subtract(rounded, drill).orThrow()
    }

    private fun Edge.onBoss() = listOf(startVertex.position, midpoint, endVertex.position).all { abs(hypot(it.x, it.z) - BOSS) < NEAR }

    /** The plate, the half boss over and in front of it, and the foot's round: a torus on the top and a cylinder down the front. */
    private fun sharpVolume(): Double {
        val plate = LENGTH * DEPTH * WIDTH
        val standing = BOSS * BOSS * acos(FRONT / BOSS) - FRONT * sqrt(BOSS * BOSS - FRONT * FRONT)
        val boss = PI * BOSS * BOSS / 2 * HEIGHT + standing / 2 * DEPTH
        val torus = integral(0.0, PI / 2) { turn ->
            val out = BOSS + ROUND - ROUND * sin(turn)
            ROUND * (1 - cos(turn)) * out * (PI - acos(FRONT / out)) * ROUND * cos(turn)
        }
        return plate + boss + torus + front()
    }

    /** The round down the front along each ray from its axis past its arc, as deep as the plate and the top's round over it. */
    private fun front(): Double {
        val reach = BOSS + ROUND
        val touch = acos((FRONT + ROUND) / reach)
        return integral(0.0, touch) { angle ->
            val off = touch - angle
            val toBoss = (BOSS * BOSS - (reach * sin(off)).pow(2)).takeIf { it > 0.0 }?.let { reach * cos(off) - sqrt(it) }
            integral(ROUND, minOf(ROUND / cos(angle), toBoss ?: reach)) { along ->
                val out = sqrt(reach * reach + along * along - 2 * reach * along * cos(off))
                val inward = (reach - out).coerceAtLeast(0.0)
                along * (DEPTH + ROUND - sqrt(ROUND * ROUND - inward * inward))
            }
        }
    }

    private fun integral(from: Double, to: Double, at: (Double) -> Double): Double {
        val step = (to - from) / STEPS
        return (0 until STEPS).sumOf { at(from + (it + 0.5) * step) } * step
    }

    private companion object {
        const val LENGTH = 20.0
        const val DEPTH = 6.0
        const val WIDTH = 20.0
        const val HEIGHT = 4.0
        const val BOSS = 5.0

        /** How far the plate's front lies from the boss's axis. */
        const val FRONT = 3.0
        const val ROUND = 0.5

        /** The deleted round's radius: the foot's round run on over so small a one would meet the plate at a shallow crease. */
        const val EASED = 0.05
        const val HOLE = 0.1
        const val STEPS = 2000
        const val NEAR = 1e-6
    }
}
