package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.check.boundedArea
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs

/**
 * Face drags generated to cover the ways a face move can go wrong, each with what it must come to: a solid of a volume
 * known in closed form, no solid at all (the face closes up or passes through its body), or, where no closed form is
 * known, a sound solid. The families are the cases of the face-move design review, section 13.6, and the refusal
 * classes of the face-move sweeps: walls leaning by angles of both signs and none (the weighted straight skeleton),
 * outlines with corners that turn back (pinching), fillets and chamfers riding along, curved walls, and far faces
 * reached and passed. Each drag's distance is placed from the geometry: before, at and past each level where the face's
 * outline changes shape ([FaceMoveOutlines]), never at a chosen step.
 *
 * The sweep's size is its count of drags, [tried]; nothing in it is timed.
 */
class FaceMoveFamilies(private val tolerance: Tolerance = Tolerance.DEFAULT) {
    /** What a generated drag must come to. */
    sealed interface Answer {
        /** A sound solid of [volume]; where [placed], the flat face dragged lies where it was sent, under its name. */
        data class Made(val volume: Double, val placed: Boolean) : Answer

        /** No solid has the face there: refused, saying why. */
        data object NoSolid : Answer

        /** A sound solid; no closed form is known, and its shape is a matter of convention. */
        data object Sound : Answer

        /** No drag: the solid as built for the family must have [volume], or every drag of it is meaningless. */
        data class Built(val volume: Double) : Answer
    }

    /**
     * One generated drag: [face] of [body] dragged [by] along its outward normal, carried whole as a drag of its location
     * carries it, or with [offset] moved along its normal everywhere, as a round face is made wider or narrower.
     */
    class Drag(
        val family: String,
        val variant: String,
        val body: Body,
        val face: FaceName,
        val by: Double,
        val answer: Answer,
        val offset: Boolean = false,
    ) {
        override fun toString() = "$family: $variant, ${if (offset) "offset" else "by"} ${short(by)}"
    }

    /** A drag that did not come to its answer: refused with [cause], made when no solid holds it, unsound or wrong. */
    data class Finding(val kind: String, val family: String, val cause: String, val drag: String)

    val findings = ArrayList<Finding>()

    var tried = 0
        private set

    /** The drags held against a volume in closed form. */
    var exact = 0
        private set

    /** Each drag of [drags] made and judged. */
    fun run(drags: List<Drag>) = drags.forEach(::judge)

    /** The findings counted by kind, family and cause, each with one drag that shows it: what a test holds. */
    fun table(): List<String> = findings.groupBy { Triple(it.kind, it.family, it.cause) }.map { (key, all) ->
        "${key.first} ${all.size} | ${key.second} | ${key.third} | e.g. ${all.first().drag}"
    }.sorted()

    private fun judge(drag: Drag) {
        tried++
        (drag.answer as? Answer.Built)?.let { built ->
            val volume = MassProperties.of(drag.body).volume
            if (abs(volume - built.volume) > tolerance.linear * MassProperties.of(drag.body).area) {
                found("built wrong", drag, "volume ${short(volume)}, answer ${short(built.volume)}")
            }
            return
        }
        val normal = drag.body.faceNamed(drag.face)?.let(::outward) ?: error("$drag: no face ${drag.face}")
        val moved = runCatching {
            if (drag.offset) {
                Shells.moveFace(drag.body, drag.face, drag.by, tolerance)
            } else {
                Shells.shiftFace(
                    drag.body,
                    drag.face,
                    normal * drag.by,
                    tolerance,
                )
            }
        }
            .getOrElse { return found("fault", drag, it.toString()) }
        when (val answer = drag.answer) {
            is Answer.Built -> Unit
            Answer.NoSolid -> if (moved is Outcome.Done) {
                found("made where no solid holds the face", drag, "volume ${short(MassProperties.of(moved.value).volume)}")
            }
            Answer.Sound -> when (moved) {
                is Outcome.Failed -> found("refused", drag, cause(moved.failure.message))
                is Outcome.Done -> unsound(moved.value)?.let { found("unsound", drag, it) }
            }
            is Answer.Made -> when (moved) {
                is Outcome.Failed -> found("refused", drag, cause(moved.failure.message))
                is Outcome.Done -> {
                    exact++
                    wrong(drag, moved.value, answer)?.let { (kind, why) -> found(kind, drag, why) }
                }
            }
        }
    }

    private fun unsound(body: Body): String? = BodyCheck.findings(body, tolerance).firstOrNull()?.let { cause(it.said.toString()) }

    /** What is wrong with [made] for [answer]: unsound, a volume off by more than its faces' tolerance allows, or the face elsewhere. */
    private fun wrong(drag: Drag, made: Body, answer: Answer.Made): Pair<String, String>? {
        val properties = MassProperties.of(made)
        // A surface off by the linear tolerance changes the volume by at most that times the solid's area.
        val volumeOff = abs(properties.volume - answer.volume) > tolerance.linear * properties.area
        return unsound(made)?.let { "unsound" to it }
            ?: ("wrong volume" to "volume ${short(properties.volume)}, answer ${short(answer.volume)}").takeIf { volumeOff }
            ?: ("misplaced" to "the face dragged is not where it was sent").takeIf { answer.placed && !placed(drag, made) }
    }

    /** Whether the flat face [drag] moved lies in [made] under its own name where it was sent; true for a face not flat. */
    private fun placed(drag: Drag, made: Body): Boolean {
        val before = drag.body.faceNamed(drag.face)
        val plane = before?.surface as? Plane ?: return true
        val at = plane.frame.origin + outward(before) * drag.by
        return made.facesCalled(drag.face).any { face ->
            (face.surface as? Plane)?.let { abs(it.signedDistance(at)) <= tolerance.linear } ==
                true
        }
    }

    private fun found(kind: String, drag: Drag, cause: String) {
        findings += Finding(kind, drag.family, cause, drag.toString())
    }

    companion object {
        const val HEIGHT = 10.0

        /** The lean of a leaning wall: enough to bring changes of shape within a few heights of the top. */
        val LEAN = PI / 12

        /** The outlines swept, counterclockwise: convex ones, and ones with corners that turn back. */
        val OUTLINES: Map<String, List<Vec2>> = mapOf(
            "square" to listOf(Vec2(0.0, 0.0), Vec2(20.0, 0.0), Vec2(20.0, 20.0), Vec2(0.0, 20.0)),
            "triangle" to listOf(Vec2(0.0, 0.0), Vec2(24.0, 0.0), Vec2(8.0, 18.0)),
            "pentagon" to listOf(Vec2(0.0, 0.0), Vec2(20.0, 0.0), Vec2(26.0, 12.0), Vec2(12.0, 22.0), Vec2(-4.0, 12.0)),
            "L" to listOf(Vec2(0.0, 0.0), Vec2(24.0, 0.0), Vec2(24.0, 8.0), Vec2(8.0, 8.0), Vec2(8.0, 20.0), Vec2(0.0, 20.0)),
            "U" to listOf(
                Vec2(0.0, 0.0),
                Vec2(24.0, 0.0),
                Vec2(24.0, 20.0),
                Vec2(16.0, 20.0),
                Vec2(16.0, 8.0),
                Vec2(8.0, 8.0),
                Vec2(8.0, 20.0),
                Vec2(0.0, 20.0),
            ),
        )

        /** A cyclic order of in, upright and out in which every pair of the three follows another once. */
        private val EVERY_PAIR = listOf(-1, -1, 0, -1, 1, 0, 0, 1, 1)

        /**
         * The lean patterns tried on an outline of [walls] walls: all upright, all in, all out, in and out by turns, one
         * wall in or out alone, and the walls following [EVERY_PAIR], so each pair of neighbouring leans comes up.
         */
        fun patterns(walls: Int): List<List<Int>> = listOf(
            List(walls) { 0 },
            List(walls) { -1 },
            List(walls) { 1 },
            List(walls) { if (it % 2 == 0) 1 else -1 },
            List(walls) { if (it == 0) 1 else 0 },
            List(walls) { if (it == 0) -1 else 0 },
            List(walls) { EVERY_PAIR[it % EVERY_PAIR.size] },
        ).distinct()

        /** [value] to four decimals, written the same on every platform: no trailing zeros, no minus on nothing. */
        fun short(value: Double): String {
            val tenThousandths = kotlin.math.round(abs(value) * DECIMALS).toLong()
            val sign = if (value < 0 && tenThousandths > 0) "-" else ""
            val fraction = (tenThousandths % DECIMALS.toLong()).toString().padStart(4, '0').trimEnd('0')
            return sign + (tenThousandths / DECIMALS.toLong()) + if (fraction.isEmpty()) "" else ".$fraction"
        }

        private const val DECIMALS = 1e4

        /** The first clause of a refusal, its numbers and face names made general, so drags that fail alike count together. */
        fun cause(said: String): String = said.substringBefore(';').replace(Regex("\"[^\"]*\""), "X")
            .replace(Regex("-?\\d+(\\.\\d+)?(e-?\\d+)?"), "#").trim()

        private fun outward(face: Face): Vec3 = face.normalAt(face.edges.firstOrNull()?.midpoint ?: face.bounds.center)

        private const val PRISM = "prism"

        private val TOP = FaceName("$PRISM.top")

        private fun side(i: Int) = FaceName("$PRISM.side$i")

        private fun prism(points: List<Vec2>, height: Double = HEIGHT): Body =
            Solids.extrude(Profile.polygon(points), Frame.WORLD, height, PRISM).orThrow()

        /** The prism on [points] with each wall turned about its foot by its lean: out for a positive lean. */
        fun leaning(points: List<Vec2>, leans: List<Double>, height: Double = HEIGHT): Body = leans.withIndex().filter { it.value != 0.0 }
            .fold(prism(points, height)) { body, (i, lean) ->
                val (a, b) = points[i] to points[(i + 1) % points.size]
                val foot = Line(Vec3(a.x, a.y, 0.0), Vec3(b.x - a.x, b.y - a.y, 0.0).normalized())
                Shells.turnFace(body, side(i), foot, lean).orThrow()
            }

        /** Walls leaning by every pattern on every outline, the top dragged out and in before, at and past each change of shape. */
        fun leaningWalls(): List<Drag> = OUTLINES.flatMap { (shape, points) ->
            patterns(points.size).mapNotNull { pattern ->
                val outline = FaceMoveOutlines(points, pattern.map { it * LEAN })
                // A pattern whose outline changes shape below the top is not a prism with leaning walls: skipped.
                outline.takeIf { o -> o.changes().none { it > 0.0 && it < HEIGHT } }?.let { pattern to it }
            }.flatMap { (pattern, outline) ->
                val body = leaning(points, pattern.map { it * LEAN })
                val volume = outline.swept(0.0, HEIGHT)
                val name = "$shape ${pattern.joinToString("") { "-0+"[it + 1].toString() }}"
                listOf(Drag("leaning walls", name, body, TOP, 0.0, Answer.Built(volume))) +
                    topDrags(outline, volume).map { (by, answer) -> Drag("leaning walls", name, body, TOP, by, answer) } +
                    listOf(
                        Drag(
                            "leaning walls",
                            name,
                            body,
                            TOP,
                            -HEIGHT / 2,
                            Answer.Made(
                                volume + outline.swept(HEIGHT, HEIGHT / 2),
                                true,
                            ),
                        ),
                        Drag("leaning walls", name, body, TOP, -HEIGHT, Answer.NoSolid),
                    )
            }
        }

        /**
         * The top dragged out by distances placed from where its outline changes shape: half way to the first change,
         * at it, between it and the next, and past the last; without end where it never changes. At and past the
         * level where the face closes up the walls meet over it: the solid is what they bound, the face gone. Past a
         * change of an outline that turns back no closed form is known.
         */
        private fun topDrags(outline: FaceMoveOutlines, volume: Double): List<Pair<Double, Answer>> {
            val changes = outline.changes().filter { it > HEIGHT }
            val closing = outline.closing(HEIGHT, up = true)
            val levels = if (changes.isEmpty()) {
                listOf(HEIGHT * 3 / 2, HEIGHT * 4)
            } else {
                val first = changes.first()
                val next = changes.getOrNull(1) ?: (first + (first - HEIGHT))
                listOf((HEIGHT + first) / 2, first, (first + next) / 2, changes.last() + (changes.last() - HEIGHT) / 2)
            }.distinct()
            val firstChange = changes.firstOrNull() ?: Double.POSITIVE_INFINITY
            return levels.map { level ->
                val by = level - HEIGHT
                by to when {
                    closing != null && level >= closing -> Answer.Made(volume + outline.swept(HEIGHT, closing), false)
                    outline.convex || level <= firstChange -> Answer.Made(volume + outline.swept(HEIGHT, level), true)
                    else -> Answer.Sound
                }
            }
        }

        /** The blends tried riding along a dragged top, each on the prism of an upright outline, by what it does to which edges. */
        private val BLENDS: List<Pair<String, (Body, Int) -> Body>> = listOf(
            "rim chamfered" to { body, walls -> Blends.chamfer(body, rim(body, walls), BLEND, "blend").orThrow() },
            "rim filleted" to { body, walls -> Blends.fillet(body, rim(body, walls), BLEND, "blend").orThrow() },
            "one rim edge chamfered" to { body, _ -> Blends.chamfer(body, rim(body, 1), BLEND, "blend").orThrow() },
            "uprights filleted" to { body, walls -> Blends.fillet(body, uprights(body, walls), BLEND, "blend").orThrow() },
            "uprights then rim filleted" to { body, walls ->
                val rounded = Blends.fillet(body, uprights(body, walls), BLEND, "upright").orThrow()
                Blends.fillet(
                    rounded,
                    rounded.edges.filter { edge ->
                        rounded.facesOn(edge).any { it.name == TOP }
                    },
                    BLEND,
                    "blend",
                ).orThrow()
            },
        )

        private const val BLEND = 2.0

        private fun rim(body: Body, walls: Int) = (0 until walls).flatMap { Blends.edgesBetween(body, TOP, side(it)) }

        private fun uprights(body: Body, walls: Int) = (0 until walls).flatMap {
            Blends.edgesBetween(body, side(it), side((it + 1) % walls))
        }

        /**
         * Fillets and chamfers riding along an upright prism's dragged top, keeping their size: the solid gains or loses
         * the prism's section, which its untouched bottom face shows, times the distance.
         */
        fun blendsRidingAlong(): List<Drag> = OUTLINES.flatMap { (shape, points) ->
            BLENDS.flatMap { (blend, make) ->
                val body = make(prism(points), points.size)
                val volume = MassProperties.of(body).volume
                val section = body.faces.single { it.name == FaceName("$PRISM.bottom") }.boundedArea()
                listOf(HEIGHT / 4, -HEIGHT / 4).map { by ->
                    Drag("blends riding along", "$shape, $blend", body, TOP, by, Answer.Made(volume + section * by, true))
                }
            }
        }

        /** Upright walls that are not flat: a slot's round ends, a D's one round side, a round hole through a block. */
        private val CURVED: Map<String, Profile> = mapOf(
            "slot" to Profile(
                ProfileLoop.Path(
                    Vec2(0.0, 0.0),
                    listOf(
                        Segment.LineTo(Vec2(20.0, 0.0)),
                        Segment.ArcTo(Vec2(20.0, 12.0), Vec2(20.0, 6.0), true),
                        Segment.LineTo(Vec2(0.0, 12.0)),
                        Segment.ArcTo(Vec2(0.0, 0.0), Vec2(0.0, 6.0), true),
                    ),
                ),
            ),
            "D" to Profile(
                ProfileLoop.Path(
                    Vec2(0.0, 0.0),
                    listOf(
                        Segment.LineTo(Vec2(12.0, 0.0)),
                        Segment.ArcTo(Vec2(12.0, 20.0), Vec2(12.0, 10.0), true),
                        Segment.LineTo(Vec2(0.0, 20.0)),
                        Segment.LineTo(Vec2(0.0, 0.0)),
                    ),
                ),
            ),
            "holed block" to Profile(Profile.rectangle(24.0, 20.0).outer, listOf(ProfileLoop.Round(Vec2(12.0, 10.0), 5.0))),
        )

        /** Cones round the top: narrowing to an apex the top reaches, and widening without end. */
        private val CONES = mapOf("narrowing cone" to (10.0 to 6.0), "widening cone" to (6.0 to 10.0))

        /** The top dragged between curved walls: upright ones add their section, cones a frustum, and at or past the apex the whole cone. */
        fun curvedWalls(): List<Drag> = CURVED.flatMap { (shape, profile) ->
            val body = Solids.extrude(profile, Frame.WORLD, HEIGHT, PRISM).orThrow()
            val volume = MassProperties.of(body).volume
            val section = body.faces.single { it.name == FaceName("$PRISM.bottom") }.boundedArea()
            listOf(HEIGHT / 2, -HEIGHT / 2).map { by ->
                Drag(
                    "curved walls",
                    shape,
                    body,
                    TOP,
                    by,
                    Answer.Made(
                        volume + section * by,
                        true,
                    ),
                )
            } +
                Drag("curved walls", shape, body, TOP, -HEIGHT, Answer.NoSolid)
        } + CONES.flatMap { (shape, radii) ->
            val (foot, crown) = radii
            val profile = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(foot, 0.0), Vec2(crown, HEIGHT), Vec2(0.0, HEIGHT)))
            val body = Solids.revolve(
                profile,
                Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
                Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
                2 * PI,
                "cone",
            ).orThrow()
            val top = body.faces.single { face -> face.surface is Plane && outward(face).z > 0.5 }.name
            val radius = { z: Double -> foot + (crown - foot) * z / HEIGHT }
            val frustum = { z: Double -> PI / 3 * z * (foot * foot + foot * radius(z) + radius(z) * radius(z)) }
            val apex = if (crown < foot) HEIGHT * foot / (foot - crown) else null
            val out = apex?.let {
                listOf(
                    (HEIGHT + it) / 2 to Answer.Made(frustum((HEIGHT + it) / 2), true),
                    it to Answer.Made(frustum(it), false),
                    2 * it to Answer.Made(frustum(it), false),
                )
            }
                ?: listOf(2 * HEIGHT to Answer.Made(frustum(2 * HEIGHT), true))
            (out + listOf(HEIGHT / 2 to Answer.Made(frustum(HEIGHT / 2), true), 0.0 to Answer.NoSolid))
                .map { (level, answer) -> Drag("curved walls", shape, body, top, level - HEIGHT, answer) }
        }

        private const val PLATE_X = 40.0
        private const val PLATE_Y = 30.0
        private const val PLATE_T = 6.0
        private const val BOSS = 10.0
        private const val BOSS_H = 8.0
        private const val POCKET = 3.0

        private fun flat(body: Body, z: Double, up: Boolean = true): FaceName = body.faces.single { face ->
            val plane = face.surface as? Plane
            plane != null && abs(plane.frame.origin.z - z) <= Tolerance.DEFAULT.linear && (outward(face).z > 0) == up
        }.name

        /**
         * Faces reaching faces that are not their neighbours: a plate's top pulled up to, onto and past a boss's top
         * (the boss taken in), the boss's top pushed down to and past the plate, and a pocket's floor pulled up to and
         * past the plate's top. Past a face pushed through its own base it is a matter of convention: a pocket or a
         * refusal.
         */
        fun farFaces(): List<Drag> {
            val area = PLATE_X * PLATE_Y
            val plate = box(PLATE_X, PLATE_Y, PLATE_T, name = "plate")
            val bossAt = Vec3((PLATE_X - BOSS) / 2, (PLATE_Y - BOSS) / 2, PLATE_T)
            val bossed = Booleans.union(plate, box(BOSS, BOSS, BOSS_H, bossAt, "boss")).orThrow()
            val bossedVolume = area * PLATE_T + BOSS * BOSS * BOSS_H
            val plateTop = flat(bossed, PLATE_T)
            val bossTop = flat(bossed, PLATE_T + BOSS_H)
            val pocketed = Booleans.subtract(plate, box(BOSS, BOSS, PLATE_T, bossAt - Vec3(0.0, 0.0, POCKET), "pocket")).orThrow()
            val floor = flat(pocketed, PLATE_T - POCKET)
            val second = Vec3(2.0, 2.0, PLATE_T)
            val twoBosses = Booleans.union(bossed, box(BOSS / 2, BOSS / 2, BOSS_H / 2, second, "low boss")).orThrow()
            val boss = BOSS * BOSS
            return listOf(
                far(
                    "plate top up half the boss",
                    bossed,
                    plateTop,
                    BOSS_H / 2,
                    Answer.Made(bossedVolume + (area - boss) * BOSS_H / 2, true),
                ),
                far("plate top up onto the boss top", bossed, plateTop, BOSS_H, Answer.Made(area * (PLATE_T + BOSS_H), true)),
                far(
                    "plate top up past the boss",
                    bossed,
                    plateTop,
                    2 * BOSS_H,
                    Answer.Made(area * (PLATE_T + 2 * BOSS_H) - boss * BOSS_H, true),
                ),
                far("boss top down half way", bossed, bossTop, -BOSS_H / 2, Answer.Made(bossedVolume - boss * BOSS_H / 2, true)),
                far("boss top down onto the plate", bossed, bossTop, -BOSS_H, Answer.Made(area * PLATE_T, true)),
                far("boss top down past the plate top", bossed, bossTop, -BOSS_H - POCKET, Answer.Sound),
                far("pocket floor up half way", pocketed, floor, POCKET / 2, Answer.Made(area * PLATE_T - boss * POCKET / 2, true)),
                far("pocket floor up onto the plate top", pocketed, floor, POCKET, Answer.Made(area * PLATE_T, true)),
                far("pocket floor up past the plate top", pocketed, floor, 2 * POCKET, Answer.Sound),
                far(
                    "plate top up between two bosses' tops",
                    twoBosses,
                    flat(twoBosses, PLATE_T),
                    BOSS_H * 3 / 4,
                    Answer.Made(area * (PLATE_T + BOSS_H * 3 / 4) + boss * BOSS_H / 4 - boss / 4 * BOSS_H / 4, true),
                ),
            )
        }

        private fun far(variant: String, body: Body, face: FaceName, by: Double, answer: Answer) =
            Drag("far faces", variant, body, face, by, answer)

        /** Every family's drags. */
        fun all(): List<Drag> = leaningWalls() + blendsRidingAlong() + curvedWalls() + farFaces() + FaceMoveRebuilt.drags()
    }
}
