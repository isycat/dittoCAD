package dittocad.render

import de.fabmax.kool.KoolConfigJvm
import de.fabmax.kool.closeContext
import de.fabmax.kool.createContext
import de.fabmax.kool.pipeline.backend.wgpu.RenderBackendWgpu4k
import de.fabmax.kool.pipeline.backend.wgpu.WgpuAhead
import de.fabmax.kool.pipeline.backend.wgpu.loseDevice
import de.fabmax.kool.platform.Lwjgl3Context
import dittocad.viewport.ModelFrame
import dittocad.viewport.Scene
import dittocad.viewport.Smoothing
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.awt.Component
import java.awt.Rectangle
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.time.Duration

/** Why a [SurfaceView] has no GPU to draw with now: none could ever be had, or the one there was stopped. */
enum class Lacking { NEVER_HAD, STOPPED }

/**
 * The [ModelView] drawn straight onto [target]: a window's or a canvas's own native surface, or pictures the interface's
 * own graphics API shows ([FrameTarget.Shared]). On a native surface the GPU presents each
 * frame there itself, in step with the screen: nothing is read back, and the window's own thread draws nothing of the
 * model. A frame is presented for each change of what is shown ([FrameDriver]), on a thread of its own.
 *
 * On a window the model takes the rectangle it is given and the rest of the surface is left to what the window draws
 * over it: an interface that is see-through where the model is shows the model under it.
 *
 * The one kool context of the JVM is made here, on the surface, for the warm-up or the first frame shown, whichever
 * comes first while the surface is showing; a GPU lost since, as when its driver stops, is let go with all that was made
 * on it, and what is shown is drawn on another as soon as one can be had. A JVM that shows its model this way does not use [Offscreen].
 */
class SurfaceView(private val target: FrameTarget) {
    constructor(surface: Component) : this(FrameTarget.OnComponent(surface))

    private val watch = SlowFrames { driver.waitingSince to frames }

    /** The thread frames are made on, once it is. */
    @Volatile private var frames: Thread? = null
    private val thread = Executors.newSingleThreadExecutor {
        Thread(it, "kool").also { frames = it }.apply {
            isDaemon = true
            // What a frame throws is told with its trace, never lost: the driver goes on to the next frame (report 398).
            setUncaughtExceptionHandler { _, thrown ->
                System.err.println("dittoCAD: a frame failed as it was presented")
                thrown.printStackTrace()
            }
        }
    }

    // Held while a frame is drawn: the surface's native window is not let go while a frame is drawn on it.
    private val drawing = Mutex()

    // Whether the surface's native window is being let go, or has been: nothing is drawn on it again.
    @Volatile private var gone = false

    init {
        target.watch(
            // The frame being drawn, if any, ends first: a frame draws without the window's thread, so it ends.
            going = { runBlocking { drawing.withLock { gone = true } } },
            // The warm-up asked for before the surface showed is drawn as it comes to show, not with the first model frame.
            shown = { thread.execute(::warmIfPending) },
        )
    }

    /** Draws a frame of [drawn] (null for warm-up) on the surface; false, drawing nothing, once its native window is going or gone. */
    private suspend fun render(drawn: DrawnFrame? = null): Boolean = drawing.withLock {
        if (gone || !target.displayable) return@withLock false
        target.renderFrame(drawn)
        backend?.isLost != true
    }

    /**
     * Does [work], which draws, and says what it came to; false where the GPU could not be had, or was lost by the end of
     * it, whatever else went wrong then: everything made on it is let go, and the frame is drawn on another ([goWithout]).
     */
    private fun onGpu(work: () -> Boolean): Boolean {
        val done = runCatching {
            if (view == null) runBlocking { start() }
            work()
        }
        if (view == null) {
            System.err.println("dittoCAD: there is no GPU to draw with: ${done.exceptionOrNull()}")
            target.renew()
            goWithout()
            return false
        }
        if (backend?.isLost != true) return done.getOrThrow()
        System.err.println("dittoCAD: the GPU is lost, as when its driver stops: another is asked for")
        letGo()
        goWithout()
        return false
    }

    /** Loses the GPU, as its driver stopping does: for the tests and the window's check. */
    fun loseGpu() = thread.submit { checkNotNull(backend) { "no GPU is drawn with yet" }.loseDevice() }.get()

    /** Lets go of the GPU that is lost and all that was made on it; what was shown is kept, to be drawn again. */
    private fun letGo() {
        losses++
        context?.let(::closeContext)
        context = null
        backend = null
        view = null
        owner = null
        sized = null
        told = 0
        toldAsked = SurfaceAsked()
        target.renew()
    }

    /** Asks for a GPU again after a while ([GraphicsAgain]), at once the first time, and draws what is shown last on it. */
    private fun goWithout() {
        val wait = gpuAgain.wait()
        if (wait > Duration.ZERO) lacks(if (losses > 0) Lacking.STOPPED else Lacking.NEVER_HAD)
        waitsForGpu = true
        later.schedule(
            {
                thread.execute {
                    waitsForGpu = false
                    // Made whether or not a frame is due: what says that there is none goes once there is.
                    if (view == null && showing()) onGpu { true }
                }
                driver.again()
            },
            wait.inWholeMilliseconds,
            TimeUnit.MILLISECONDS,
        )
    }

    // Set on the frames' thread, read by [ready] on the window's.
    @Volatile private var view: ModelView? = null

    /** The GPU the frames are drawn with, once the first is, and kool's context on it: none while it is lost. */
    @Volatile private var backend: RenderBackendWgpu4k? = null
    private var context: Lwjgl3Context? = null

    /** Told, on the frames' thread, why there is no GPU to draw with, and null once there is one again. */
    @Volatile var lacks: (Lacking?) -> Unit = {}
    private val gpuAgain = GraphicsAgain()

    /** Whether nothing is drawn until the GPU is asked for again, a while after it could not be had. */
    private var waitsForGpu = false

    /** How many times the GPU was lost since this was made, each time let go for another. */
    @Volatile var losses = 0
        private set

    /** Shows the frame shown last again a little later, where its surface gave nothing to draw it into. */
    private val later = Executors.newSingleThreadScheduledExecutor { Thread(it, "kool again").apply { isDaemon = true } }

    /** How many more times the frame shown last is tried by itself; all of them again once a frame is presented. */
    private var tries = TRIES

    /** Which scene asked for was last told of as shown. */
    private val firstShown = FirstShown()

    /** The scene the frame drawn last showed: the one asked for, or one standing in for it. */
    private var drawnScene: Scene? = null

    /** What the frame presented last was a view of. */
    private var owner: Any? = null

    /** The surface's size in pixels when a frame was last drawn. */
    private var sized: Pair<Int, Int>? = null
    private val driver = FrameDriver<Shown>(thread::execute, { a, b -> a.at == b.at && FrameKey(a.frame) == FrameKey(b.frame) }, ::present)
    private val stats = FrameStats.of("surface")

    /** Called on the frames' thread after each frame presented: a shared picture's interface draws it then. */
    @Volatile var presented: () -> Unit = {}

    /** How many frames have been presented, and how many changes of what is shown were asked for. */
    val presents: Int get() = driver.presents

    /** Whether a frame is being presented or due. */
    val presenting: Boolean get() = driver.presenting
    val changes: Int get() = driver.changes

    /** How many frames the surface gave nothing to draw into, as while its window changes size: each was shown again. */
    val skipped: Int get() = backend?.framesSkipped ?: 0

    /** How the surface presents frames, once the first is drawn: Fifo, or Mailbox where it is asked for and offered. */
    val presentMode: String get() = backend?.presentModeName ?: "none yet"

    /** What asking the surface for its frames' textures has come to: how often it gave none, and how long it took. */
    val asked: SurfaceAsked get() = backend?.surfaceAsked ?: SurfaceAsked()

    /** How many times the GPU has refused something asked of it, and what it refused last: none, where all is well. */
    val refusals: Int get() = backend?.uncapturedErrors ?: 0
    val lastRefusal: String? get() = backend?.lastUncapturedError

    /**
     * Shows [frame] in the rectangle [at] of the surface, in its pixels, or over all of it where [at] is null: presented
     * off the calling thread, unless it draws as the frame shown last does in the same place. [shown] is called from
     * that thread once a frame drawing [frame]'s scene is presented, the first to, never one standing in for it.
     */
    fun show(frame: ModelFrame, at: Rectangle? = null, shown: () -> Unit = {}) = synchronized(ready) {
        lastAsked = Asked(frame, at, shown)
        driver.show(shownFor(frame, at, shown))
    }

    /**
     * Body meshes' runs as the GPU takes them, made ahead on [packers] so the frames' thread only uploads them: kept for a
     * scene's shares and for those of the scene asked for before it.
     */
    private val packs = RunsAhead(kept = 2 * PACKERS)
    private val packers = Executors.newFixedThreadPool(PACKERS) { Thread(it, "dittoCAD packs").apply { isDaemon = true } }

    /** What draws [frame] now: itself, or the frame standing in while its scene's packs are made. Guarded by [ready]. */
    private fun shownFor(frame: ModelFrame, at: Rectangle?, shown: () -> Unit) =
        Shown(ready.pass(frame), frame.scene, at, shown, System.nanoTime())

    /** What [show] was asked for last. Guarded by [ready]. */
    private var lastAsked: Asked? = null

    /** The frames whose scenes' packs are made, and those standing in for the rest meanwhile. */
    private val ready: ReadyFrames = ReadyFrames(packs, packers, PACKERS) {
        synchronized(ready) { lastAsked?.let { (frame, at, shown) -> driver.show(shownFor(frame, at, shown)) } }
    }

    /** The batches too big to join on the frames' thread, joined on [packers] while the scene shown last stands in. */
    private val joins = JoinsAside(packs, packers, JOINED_ON_FRAMES_THREAD) { driver.again() }

    /** How many frames stood in for one whose scene's meshes were not yet made ready for the GPU, or joined. */
    val stoodIn: Int get() = ready.stoodIn + joins.stoodIn

    /** How many batches' meshes were joined off the frames' thread, too many to join on it. */
    val joinedAside: Int get() = joins.joinedAside

    /** How many bodies drawn alone, seen through, the frames' thread made ready for the GPU itself. */
    val packedOnFramesThread: Int get() = packs.madeOnUse

    /** How many batches' meshes the frames' thread joined itself, none being joined ahead for them. */
    val joinedOnFramesThread: Int get() = packs.joinedOnUse

    /** When each frame reached the surface, and when the window gave what it shows: what the pace check measures. */
    val presentTimes = PresentTimes()

    /** When the frame being presented was begun on the frames' thread. */
    private var began = 0L

    /** When the warm-up is drawn: as the surface first shows, and only ahead of the first model frame. */
    private val warmUpDue = WarmUpDue()

    /** Whether the warm-up is behind the surface: drawn, every pipeline compiled and native call linked, or never to be. */
    @Volatile var warmed = false
        private set

    /** The smoothing the warm-up draws in: the one the view draws in. */
    @Volatile private var warmSmoothing = Smoothing.FAST

    /** When the GPU's context was made and when the warm-up was drawn, on [System.nanoTime]'s clock; 0 until then. */
    @Volatile var contextMadeAt = 0L
        private set

    @Volatile var warmedAt = 0L
        private set

    /** When the warm-up was asked for, when the surface was first seen showing, and when the context was asked for. */
    @Volatile var warmUpAskedAt = 0L
        private set

    @Volatile var shownAt = 0L
        private set

    @Volatile var contextAskedAt = 0L
        private set

    /**
     * Draws the warm-up frames of [smoothing] ([warmUpFramesFor]) on the surface in a corner, then nothing: to be called
     * as the window is made, before anything of the surface is seen, so the GPU's context is made and a model's first
     * picture compiles and links nothing. Done on the frames' own thread as soon as the surface shows, ahead of any model
     * frame; never after one ([WarmUpDue]).
     */
    fun warmUp(smoothing: Smoothing = Smoothing.FAST) {
        warmSmoothing = smoothing
        if (warmUpAskedAt == 0L) warmUpAskedAt = System.nanoTime()
        thread.execute {
            warmUpDue.ask()
            warmIfPending()
        }
    }

    /** Whether the surface shows, with a size, its window not minimized: whether anything can be presented on it. */
    private fun showing() = !gone && target.showing()

    /** Draws the warm-up where it is due ([WarmUpDue]) and the surface shows; else leaves it until it shows. */
    private fun warmIfPending() {
        if (shownAt == 0L && showing()) shownAt = System.nanoTime()
        if (!warmUpDue.take(showing())) {
            warmed = warmUpDue.settled
            return
        }
        val warm = watch.over {
            onGpu { warmFrames() }
        }
        if (!warm) return
        warmed = true
        warmedAt = System.nanoTime()
        backend?.pipelineManager?.let { made ->
            warmUpCompiled = "${made.pipelinesMade} pipelines made in ${TimeUnit.NANOSECONDS.toMillis(made.pipelineNanos)} ms, " +
                "${made.shaderModulesMade} shader modules in ${TimeUnit.NANOSECONDS.toMillis(made.shaderModuleNanos)} ms"
        }
    }

    /** Draws the warm-up's frames; false where the surface went, or the GPU was lost, meanwhile. */
    private fun warmFrames(): Boolean = runBlocking {
        val model = checkNotNull(view)
        warmUpFramesFor(warmSmoothing).all { frame ->
            model.show(frame)
            model.place(ModelPlace(0, 0, frame.framing.width, frame.framing.height))
            // A picture takes a new size or smoothing with the frame after: both are drawn.
            render() && render()
        }
    }

    /** What the GPU compiled for the warm-up ([warmUp]), and how long it took: none until it is drawn. */
    @Volatile var warmUpCompiled: String? = null
        private set

    /** Presents the frame shown last again: the surface lost what it showed, or has only now come to be. */
    fun again() = driver.again()

    /**
     * Where presenting stands, for a check that waited on a frame in vain: the driver, the frame being made and where its
     * thread is, whether the surface is showing, and what the GPU last said of it.
     */
    val standing: String
        get() = "${driver.standing}; ${watch.standing()}; " +
            "${target.describe()}, $tries tries left, warm-up behind it $warmed; " +
            "last frame presented ${backend?.isLastFramePresented}, $skipped skipped, $refusals refused (last: $lastRefusal), " +
            "surface $asked"

    /**
     * Draws [shown] and presents it; false where the surface is not showing, has no size yet, or gave nothing to draw
     * into, as it does while its window is changing size. Such a frame is shown again by itself shortly after, a few
     * times at most: a window that has stopped changing size gives its texture again, and one made visible or given a
     * size shows its frame again in any case.
     */
    private fun present(shown: Shown): Boolean {
        // While there is no GPU the frame is kept, and drawn once there is one ([goWithout]).
        if (!showing() || waitsForGpu) return false
        warmIfPending()
        if (waitsForGpu) return false
        began = System.nanoTime()
        return watch.over { onGpu { presentOn(shown) } }.also { presented ->
            if (presented) {
                tries = TRIES
                warmUpDue.presented()
                warmed = warmUpDue.settled
            } else if (tries > 0 && !waitsForGpu) {
                tries--
                later.schedule(driver::again, AGAIN_MILLIS, TimeUnit.MILLISECONDS)
            }
        }
    }

    private fun presentOn(shown: Shown): Boolean {
        runBlocking {
            // The window may have changed size since the rectangle was laid out: no more of it than the surface has.
            val within = shown.at?.intersection(pixels()) ?: pixels()
            // Nothing of the view's place is on the surface yet: nothing is presented, not even the clearing below,
            // which left the surface dark until the next change (owner, 2026-11-17), and it is tried again when shown again.
            if (within.isEmpty) return@runBlocking false
            val model = checkNotNull(view)
            model.place(ModelPlace(within.x, within.y, within.width, within.height))
            val drawn = shown.frame.owner?.let { DrawnFrame(it, shown.frame.framing.camera, shown.frame.viewFrame) }
            if (shown.frame.owner !== owner) {
                // Another view's model is on the surface: it is cleared at once, before this one's is made ready, which
                // for a large model takes seconds the last document's would stay up for (report 387).
                owner = shown.frame.owner
                model.show(shown.frame.emptied())
                render(drawn)
            }
            model.show(joins.pass(shown.frame, model::toJoin).also { drawnScene = it.scene })
            // kool takes a new size with the frame after the one it first sees it in, as [Offscreen.render] allows for:
            // that frame is drawn and not kept. The size in pixels: a window moved to a screen of another scale keeps
            // its size in points, and its surface takes the new one only with the next frame.
            val size = pixels().let { it.width to it.height }
            val settling = model.takeUnsettled()
            if (size != sized || settling) {
                render(drawn)
                // A surface that gave nothing to draw this frame into is not asked again for the one after it, which
                // may wait on it as long again: both are drawn when the frame is shown again.
                if (backend?.isLastFramePresented == false) {
                    sized = null
                    tellWaits()
                    return@runBlocking false
                }
                sized = size
            }
            render(drawn)
            tellRefusals()
            tellWaits()
            backend?.isLastFramePresented != false
        }.also { if (!it) return false }
        presented()
        stats?.count(driver.changeInterval)
        // A state presented again, as the window was moved or a present was refused, was not given anew: it is timed from
        // when it was begun again, not from when the window first gave it, which counted a still view as a late frame.
        presentTimes.record(System.nanoTime(), if (shown.presented) began else shown.given, began)
        shown.presented = true
        drawnScene?.let { drawn -> firstShown.presented(drawn, shown.asked, shown.shown) }
        return true
    }

    /** How many of the GPU's refusals have been written to the error stream. */
    private var told = 0

    /** Writes what the GPU refused since last asked to the error stream: the frame goes on, and nothing is lost unsaid. */
    private fun tellRefusals() {
        val gpu = backend ?: return
        val refused = gpu.uncapturedErrors
        if (refused == told) return
        told = refused
        System.err.println("dittoCAD: the GPU refused what a frame asked of it ($refused so far): ${gpu.lastUncapturedError}")
    }

    /** What asking the surface had come to when it was last written to the error stream. */
    private var toldAsked = SurfaceAsked()

    /**
     * Writes to the error stream that the surface was late with a texture, or took long to give one, since last asked:
     * the frames' thread stood still for that long, and nothing else says so. A surface out of date that gives its
     * texture once configured again, as while its window changes size, is counted and not written.
     */
    private fun tellWaits() {
        val now = asked
        val since = now - toldAsked
        // A longer ask than any before, where it is a slow one.
        val slower = now.longestMillis > maxOf(toldAsked.longestMillis, SLOW_ASK_MILLIS)
        if (since.late == 0 && !slower) return
        toldAsked = now
        System.err.println("dittoCAD: the surface kept a frame waiting for its texture: since last told, $since")
    }

    /** The surface in its pixels: what lies inside a window's borders, at the scale of its screen. */
    private fun pixels(): Rectangle = target.pixels()

    private suspend fun start() {
        contextAskedAt = System.nanoTime()
        val made = createContext(
            KoolConfigJvm(
                renderBackend = RenderBackendWgpu4k,
                windowSubsystem = target.subsystem,
                useOpenGlFallback = false,
                asyncSceneUpdate = false,
                // One sample per pixel: no anti-aliasing.
                numSamples = 1,
                storageDir = System.getProperty("java.io.tmpdir") + "/dittocad-kool",
                httpCacheDir = System.getProperty("java.io.tmpdir") + "/dittocad-kool-http",
            ),
        )
        context = made
        backend = (made.backend as? RenderBackendWgpu4k)?.also { gpu ->
            // Fifo unless -Ddittocad.presentMode=mailbox asks for Mailbox: under Mailbox the reference view went dark
            // between frames and came back on each hover (2026-11-17), where Fifo had shown it for weeks.
            gpu.mailboxWanted = System.getProperty(PRESENT_MODE).equals("mailbox", ignoreCase = true)
        }
        contextMadeAt = System.nanoTime()
        ModelView(packs = packs).also {
            HeldGeometry.view(it, "surface")
            made.scenes += it.kool
            view = it
            gpuAgain.had()
            lacks(null)
        }
    }

    private companion object {
        /** How many times a frame its surface gave no texture for is shown again by itself, and how long after each. */
        const val TRIES = 40

        /** The most corners and triangles a frame works out into batches on the frames' thread: a few milliseconds' work. */
        const val JOINED_ON_FRAMES_THREAD = 100_000L
        const val AGAIN_MILLIS = 25L

        /** An ask for a texture that takes longer than this is told of: several frames went by while it waited. */
        const val SLOW_ASK_MILLIS = 100L

        /** The property that asks for a present mode other than the default, Fifo: `mailbox`. */
        const val PRESENT_MODE = "dittocad.presentMode"

        /** Threads making body meshes ready for the GPU ahead of the frames' thread: half the processors, four at most. */
        val PACKERS = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, MOST_PACKERS)
        const val MOST_PACKERS = 4
    }

    /** A frame asked for, where on the surface it is shown, and what is called once it is presented. */
    private data class Asked(val frame: ModelFrame, val at: Rectangle?, val shown: () -> Unit)

    /** The frame to draw for one asked for showing [asked], which it may stand in for. */
    private class Shown(val frame: ModelFrame, val asked: Scene, val at: Rectangle?, val shown: () -> Unit, val given: Long) {
        /** Whether it has been presented once already. */
        var presented = false
    }
}

/**
 * Tells of a frame that takes far too long, while it is still being made: once [SLOW_SECONDS] have gone by, where the
 * thread making it stands is written to the error stream, so a frame that never ends says where it is stuck (report 398:
 * a drag presented nothing for 30 s once, and nothing said why). It watches from a thread of its own that sleeps between
 * looks, and writes once a frame.
 */
private class SlowFrames(private val waiting: () -> Pair<Long, Thread?>) {
    /** The thread making a frame, and when it began, in nanoseconds; null between frames. */
    @Volatile private var making: Pair<Thread, Long>? = null

    /**
     * Where the frame being made stood each time it was looked at, past [SAMPLE_AFTER_MILLIS], where the JVM is started
     * with -Ddittocad.stallWatch=true: what a frame slower than [TOLD_MILLIS] is told with. Guarded by this.
     */
    private val samples: HashMap<String, Int>? = if (System.getProperty(STALL_WATCH) == "true") HashMap() else null
    private var told = 0

    init {
        Thread({
            var slowTold: Pair<Thread, Long>? = null
            var looked = 0L
            while (true) {
                Thread.sleep(if (samples != null) SAMPLE_MILLIS else LOOK_MILLIS)
                val now = making
                val took = now?.let { System.nanoTime() - it.second } ?: 0L
                if (now != null && samples != null && took > SAMPLE_AFTER_MILLIS * NANOS_PER_MILLI) {
                    val at = now.first.stackTrace.take(SAMPLED_FRAMES).joinToString(" < ")
                    synchronized(this) { if (making === now) samples.merge(at, 1, Int::plus) }
                }
                if (now == null && samples != null) heldWhileWaiting()
                val slow = now != null && took > SLOW_SECONDS * NANOS
                if (slow && now !== slowTold && System.nanoTime() - looked > NANOS) {
                    slowTold = now
                    looked = System.nanoTime()
                    System.err.println("dittoCAD: a frame has taken over $SLOW_SECONDS s; its thread is at:")
                    checkNotNull(now).first.stackTrace.forEach { System.err.println("    at $it") }
                }
            }
        }, "slow frames").apply { isDaemon = true }.start()
    }

    /**
     * Where the frames' thread stood while a state waited past [SAMPLE_AFTER_MILLIS] and no frame was being made: what
     * held it, told as the frame is begun. A hover's frame was presented 0.85 s after the window gave it on the RC
     * buggy, made in under 15 ms (2026-11-24).
     */
    private val held = HashMap<String, Int>()
    private var heldSince = 0L

    private fun heldWhileWaiting() {
        // Asked as the view is still being made, the driver is not there yet.
        val (since, frames) = runCatching(waiting).getOrNull() ?: return
        if (since == 0L || frames == null || System.nanoTime() - since < SAMPLE_AFTER_MILLIS * NANOS_PER_MILLI) return
        val at = frames.stackTrace.take(SAMPLED_FRAMES).joinToString(" < ")
        synchronized(this) {
            if (making != null) return
            if (heldSince != since) {
                held.clear()
                heldSince = since
            }
            held.merge(at, 1, Int::plus)
        }
    }

    /** The frame being made now, if any: for how long, and where its thread stands. */
    fun standing(): String {
        val now = making ?: return "no frame being made"
        val millis = (System.nanoTime() - now.second) / NANOS_PER_MILLI
        return "a frame being made for $millis ms, at " + now.first.stackTrace.take(SHOWN_FRAMES).joinToString(" < ")
    }

    /** Runs [frame], watched. */
    fun <T> over(frame: () -> T): T {
        val began = Thread.currentThread() to System.nanoTime()
        making = began
        try {
            return frame()
        } finally {
            synchronized(this) {
                making = null
                tell(began.second)
            }
        }
    }

    /** Prints where a frame that began at [began] stood, where it took over [TOLD_MILLIS] and few have been told. */
    private fun tell(began: Long) {
        val samples = samples ?: return
        if (held.isNotEmpty()) {
            val waited = (began - heldSince) / NANOS_PER_MILLI
            if (waited > TOLD_MILLIS && told < MOST_TOLD) {
                told++
                println("stall watch, the model's frame: begun $waited ms after its state was given, ${held.values.sum()} looks")
                held.entries.sortedByDescending { it.value }.take(TOLD_PLACES).forEach { (at, count) -> println("    $count x $at") }
            }
            held.clear()
            heldSince = 0L
        }
        val millis = (System.nanoTime() - began) / NANOS_PER_MILLI
        if (millis > TOLD_MILLIS && told < MOST_TOLD) {
            told++
            println("stall watch, the model's frame: $millis ms on the GPU's thread, ${samples.values.sum()} looks")
            samples.entries.sortedByDescending { it.value }.take(TOLD_PLACES).forEach { (at, count) -> println("    $count x $at") }
        }
        samples.clear()
    }

    private companion object {
        const val SLOW_SECONDS = 5L
        const val LOOK_MILLIS = 1000L
        const val NANOS = 1_000_000_000L
        const val NANOS_PER_MILLI = 1_000_000L
        const val SHOWN_FRAMES = 12
        const val STALL_WATCH = "dittocad.stallWatch"

        /** How often a frame being made is looked at, once it has taken [SAMPLE_AFTER_MILLIS]. */
        const val SAMPLE_MILLIS = 5L
        const val SAMPLE_AFTER_MILLIS = 20L

        /**
         * A frame slower than this is told, [MOST_TOLD] of them at most, each by its [TOLD_PLACES] places looked at most:
         * 60 ms, or what -Ddittocad.stallWatch.millis says.
         */
        val TOLD_MILLIS: Long = java.lang.Long.getLong("dittocad.stallWatch.millis", 60L)
        const val MOST_TOLD = 30
        const val TOLD_PLACES = 6
        const val SAMPLED_FRAMES = 25
    }
}

/**
 * Frames counted and printed once a second, where the JVM is started with -Ddittocad.frameStats=true: how many frames
 * reached the screen in each second and the longest wait between two of them, for measuring a build by hand. Counts nothing and prints nothing otherwise.
 */
class FrameStats private constructor(private val name: String) {
    private var frames = 0
    private var since = System.nanoTime()
    private var last = since
    private var longest = 0L

    /** The screen's refresh period, where dittocad.frameStats.hz says it: intervals of more than one are missed refreshes. */
    private val period = System.getProperty("dittocad.frameStats.hz")?.toDoubleOrNull()?.let { (SECOND / it).toLong() }
    private var missed = 0

    /** Of [missed], those where the window's new state itself came late: the window's thread, not the GPU's, missed. */
    private var windowLate = 0

    /** Counts a frame, and prints the count of each second gone by with the longest wait between two frames in it. */
    @Synchronized
    fun count(changeInterval: Long = 0L) {
        frames++
        val now = System.nanoTime()
        longest = maxOf(longest, now - last)
        // An interval of more than one and a half refreshes missed one at least; each further period, one more.
        period?.let { p ->
            if (now - last > p + p / 2) {
                val skipped = ((now - last + p / 2) / p - 1).toInt()
                missed += skipped
                if (changeInterval > p + p / 2) windowLate += skipped
            }
        }
        last = now
        if (now - since >= SECOND) {
            val skipped = if (period != null) ", $missed refreshes missed, $windowLate of them waiting for the window" else ""
            println("frames $name: $frames in ${(now - since) / MILLISECOND} ms, the longest wait ${longest / MILLISECOND} ms$skipped")
            frames = 0
            longest = 0
            missed = 0
            windowLate = 0
            since = now
        }
    }

    companion object {
        private const val SECOND = 1_000_000_000L
        private const val MILLISECOND = 1_000_000L

        /** Frame counting named [name], or null where the JVM was not asked for it. */
        fun of(name: String): FrameStats? = if (System.getProperty("dittocad.frameStats") == "true") FrameStats(name) else null
    }
}

/**
 * Has wgpu's library loaded, its instance made and the machine's adapters found on a thread of their own, as the app
 * starts ([WgpuAhead]): the GPU's context on the window, made later, takes them ready.
 */
fun startGpuAhead(sharing: Boolean = false) = WgpuAhead.start(sharing)

/** Whether a context took what was started ahead ([startGpuAhead]), nothing of it made again. */
val gpuAheadUsed: Boolean get() = WgpuAhead.used

/** When wgpu was started ahead ([startGpuAhead]) and when it had all made, on [System.nanoTime]'s clock; 0 until then. */
fun gpuAheadTimes(): Pair<Long, Long> = WgpuAhead.startedAt to WgpuAhead.madeAt
