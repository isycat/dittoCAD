package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.carriedBody
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A slab with a round side let into a boss, its foot filleted along its top and down round its side, where the boss's
 * bottom edge is rounded by less: that small round runs on along the fillet's end and fades out where the slab turns flat.
 */
class FilletUnderAFadingRoundTest {
    private val sharp: Body = run {
        val boss = Solids.extrude(Profile.circle(BOSS, Vec2(0.0, 0.0)), Frame(Vec3.ZERO, Vec3.X, Vec3.Y), 33.0, "boss").orThrow()
        val slab = box(WIDE, LONG, 2 * SIDE, Vec3.ZERO, "slab")
        val side = Solids.extrude(Profile.circle(SIDE, Vec2(WIDE, SIDE)), Frame(Vec3.Y * LONG, Vec3.X, Vec3.Z), LONG, "side").orThrow()
        val whole = Booleans.union(boss, Booleans.union(slab, side).orThrow()).orThrow()
        Booleans.subtract(whole, box(60.0, 120.0, 80.0, Vec3(-60.0, -60.0, -20.0), "cut")).orThrow()
    }

    /** The foot filleted at [radius], and the bottom edge rounded after it. */
    private fun filleted(radius: Double): Body {
        val foot = sharp.edges.filter { edge ->
            val beside = sharp.facesOn(edge).map { it.name.value }
            beside.any { it.startsWith("boss.side") } && beside.any { it.startsWith("slab") || it.startsWith("side") }
        }
        val footed = Blends.fillet(sharp, foot, radius, "foot").orThrow()
        val low = footed.edges.filter { edge ->
            abs(edge.midpoint.z) < 1e-6 &&
                footed.facesOn(edge).any { it.name.value.startsWith("foot") || it.name.value.startsWith("boss.side") }
        }
        return Blends.fillet(footed, low, LOW, "low").orThrow()
    }

    /** The part as a file gives it back, its faces named by their number alone. */
    private val file: Body = filleted(FOOT).let { made ->
        val named = made.faces.withIndex().associate { (i, face) ->
            face to
                listOf(
                    Face(
                        face.surface,
                        face.forward,
                        face.loops,
                        FaceName(if (face.name.value.startsWith("foot")) "f$i" else "s$i"),
                        face.origins,
                    ),
                )
        }
        carriedBody(made, named, emptyList())
    }
    private val feet = file.faces.filter { it.name.value.startsWith("f") }

    /** The fillet round the slab's side is read as one, on the boss and the side, though the small round runs smoothly into it as well. */
    @Test
    fun theFilletIsReadWhereTheSmallRoundFadesOut() {
        val round = checkNotNull(Rounds.roundOf(file, feet.single { it.surface is Pipe }.name))
        assertEquals(FOOT, round.radius, 1e-9)
        assertEquals(feet.map { it.name }.toSet(), round.chain)
    }

    @Test
    fun theFilletChangesSizeFromEitherPiece() = feet.forEach { foot -> resized(setOf(foot.name), alone = false) }

    @Test
    fun theFilletChangesSizeWhereItLies() = resized(feet.map { it.name }.toSet(), alone = true)

    private fun resized(faces: Set<FaceName>, alone: Boolean) {
        val made = Rounds.resize(file, faces, WIDER, alone = alone).orThrow()
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(file), Tolerance.DEFAULT))
        assertEquals(file.faces.size, made.faces.size)
        assertEquals(filleted(WIDER).properties.volume, made.properties.volume, 1e-4)
    }

    private companion object {
        const val BOSS = 25.3
        const val WIDE = 11.5
        const val LONG = 32.25
        const val SIDE = 3.5
        const val FOOT = 1.5
        const val WIDER = 2.0
        const val LOW = 0.3
    }
}
