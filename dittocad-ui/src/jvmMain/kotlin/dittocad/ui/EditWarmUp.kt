package dittocad.ui

import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The edits a user makes first on a file just opened, a cut, a round post chamfered, a face pulled and a fillet resized,
 * made ahead on a small rounded block of the warm-up's own, each evaluated and meshed, then taken back: the kernel's and the evaluator's
 * code they run is then loaded and compiled before the user's first edit, not during it. Measured headless on a fresh
 * open (2026-12-03), the cup's first cut was 272 ms with nothing warmed, 202 ms after this warm-up, and 70 to 100 ms once
 * warm; its first pull 266, 180 and about 100 ms. In the exe's AOT training run it runs as well, so the cache trained
 * there holds these classes and what was learnt of their methods.
 *
 * It runs once a process ([start]), on a thread of its own at the lowest priority once the first file has opened, or at
 * once where the app opens on its start page, and its model and what the thread kept go when it ends. It never fails
 * what the user does: a failure of its own goes to the error log and ends it.
 */
object EditWarmUp {
    private val started = AtomicBoolean(false)

    /** Starts the warm-up on a thread of its own, the first time it is asked to; does nothing after that. */
    fun start() {
        if (!started.compareAndSet(false, true)) return
        Thread(::runLogged, "edit warm-up").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }.start()
    }

    /**
     * The warm-up made to the end on the calling thread, as the exe's AOT training run makes it: whether every edit of
     * it held, so the code it compiled is the code a user's first edits run.
     */
    fun madeHolding(): Boolean = run() == SIZES.flatMap { EDITS }

    private fun runLogged() {
        runCatching(::run).onFailure { failed -> System.err.println("The edit warm-up stopped: ${failed.stackTraceToString()}") }
    }

    /** The warm-up's edits, made on the calling thread at each of [SIZES]: the edits that held, in order. */
    internal fun run(): List<String> {
        val (blocked, block) = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm"))
        val body = BodyId(block.value)
        val (part, round) = blocked.adding("round", BlendFeature(emptyList(), "2 mm", bodies = listOf(body)))
        val session = Session(part, TITLE)
        val base = session.document
        session.resultOf(part.id).meshes
        val held = mutableListOf<String>()
        fun made(what: String, change: (Part) -> Part) {
            session.changeDocument(base.updatingPart(part.id, change))
            val result = session.resultOf(part.id)
            result.meshes
            if (result.holds) held += what
            session.changeDocument(base)
            session.resultOf(part.id).meshes
        }
        // Each edit made at each of its sizes in turn: by the third, what each runs is compiled at the higher tier.
        SIZES.forEach { (hole, pull, fillet) ->
            made(CUT) { p ->
                val through = ExtrudeFeature(
                    ProfileDefinition.Circle(hole),
                    DEPTH,
                    origin = listOf(ZERO, ZERO, ABOVE),
                    operation = Operation.Cut(),
                )
                p.adding(CUT, through).first
            }
            made(CHAMFER) { p ->
                val pillar = ExtrudeFeature(ProfileDefinition.Circle(hole), ABOVE, origin = listOf(ZERO, ZERO, ABOVE))
                val (posted, post) = p.adding("post", pillar)
                val rim = EdgeReference(FaceReference("${post.value}.bottom"), FaceReference("${post.value}.side0"))
                posted.adding(CHAMFER, BlendFeature(listOf(rim), pull, BlendShape.CHAMFER)).first
            }
            made(PULL) { p -> p.adding(PULL, FaceMoveFeature(FaceReference("${block.value}.top"), pull, body)).first }
            made(RESIZE) { p -> p.updating(round) { f -> f.copy(definition = (f.definition as BlendFeature).copy(size = fillet)) } }
        }
        return held
    }

    /** The warm-up's edits, each at its sizes: the radius of a hole and a post, how far the top is pulled and the post chamfered, and the fillet's new size. */
    internal val SIZES = listOf(
        Triple("5 mm", "1 mm", "2.5 mm"),
        Triple("6 mm", "1.5 mm", "3 mm"),
        Triple("7 mm", "2 mm", "1.5 mm"),
    )
    internal const val CUT = "cut"
    internal const val CHAMFER = "chamfer"
    internal const val PULL = "pull"
    internal const val RESIZE = "resize"

    /** The edits made at each of [SIZES], in order. */
    internal val EDITS = listOf(CUT, CHAMFER, PULL, RESIZE)
    private const val TITLE = "Edit warm-up"
    private const val DEPTH = "-40 mm"
    private const val ABOVE = "30 mm"
    private const val ZERO = "0 mm"
}
