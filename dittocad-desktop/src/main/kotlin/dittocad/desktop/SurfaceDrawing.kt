package dittocad.desktop

import dittocad.render.PresentTimes
import dittocad.render.SurfaceAsked
import dittocad.render.SurfacePicture
import dittocad.render.SurfaceView
import dittocad.ui.ModelSurface
import dittocad.viewport.Smoothing

/**
 * Has the GPU draw on the window's surface what makes a model's first picture and first turns quick: every pipeline
 * compiled, every native call linked. Call once the window shows, while nothing of its surface is seen.
 */
internal fun ModelSurface.warmUp(smoothing: Smoothing) = (this as? ViewedSurface)?.warmUp(smoothing)

/** When the GPU's context was made and the warm-up drawn, on [System.nanoTime]'s clock; 0 until then or off the window. */
internal val ModelSurface.contextMadeAt: Long get() = (this as? ViewedSurface)?.view?.contextMadeAt ?: 0L
internal val ModelSurface.warmedAt: Long get() = (this as? ViewedSurface)?.view?.warmedAt ?: 0L

/** What the GPU compiled for the warm-up and how long it took; null until it is drawn or off the window. */
internal val ModelSurface.warmUpCompiled: String? get() = (this as? ViewedSurface)?.view?.warmUpCompiled

/** When the warm-up was asked for, the surface first seen showing and the context asked for; 0 until then or off the window. */
internal val ModelSurface.startMarks: Triple<Long, Long, Long>
    get() = (this as? ViewedSurface)?.view?.let { Triple(it.warmUpAskedAt, it.shownAt, it.contextAskedAt) } ?: Triple(0L, 0L, 0L)

/** Whether the warm-up has been drawn ([warmUp]); true where the model is not drawn on the window's surface. */
internal val ModelSurface.warmed: Boolean get() = (this as? ViewedSurface)?.warmed ?: true

/** How many frames the GPU has presented on the window's surface: what --window-check counts. */
internal val ModelSurface.presented: Int get() = (this as? ViewedSurface)?.presents ?: 0

/** Whether the GPU is presenting a frame on the window's surface, or has one due. */
internal val ModelSurface.presenting: Boolean get() = (this as? WindowSurface)?.view?.presenting == true

/**
 * How many frames the window's surface gave nothing to draw into, as it does while the window changes size, and how
 * many times the GPU refused something asked of it, with what it refused last: what --window-check's resizing counts.
 */
internal val ModelSurface.skipped: Int get() = (this as? ViewedSurface)?.view?.skipped ?: 0
internal val ModelSurface.refusals: Int get() = (this as? ViewedSurface)?.view?.refusals ?: 0

/** What asking the window's surface for its frames' textures has come to: what the checks print of its waits. */
internal val ModelSurface.asked: SurfaceAsked get() = (this as? ViewedSurface)?.view?.asked ?: SurfaceAsked()

/** The model as last drawn on the window's surface, read back from the GPU, for a screenshot; null where none is. */
internal fun ModelSurface.picture(): SurfacePicture? = (this as? ViewedSurface)?.view?.picture()

/** When each frame reached the window's surface, and when the window gave what it shows; null where none is drawn there. */
internal val ModelSurface.presentTimes: PresentTimes? get() = (this as? ViewedSurface)?.view?.presentTimes

/**
 * How many frames stood in for one whose scene's meshes were not yet made ready for the GPU, and how many meshes the
 * frames' thread made ready itself: what the orbit check prints of new results arriving while the view turns.
 */
internal val ModelSurface.stoodIn: Int get() = (this as? ViewedSurface)?.view?.stoodIn ?: 0
internal val ModelSurface.packedOnFramesThread: Int get() = (this as? ViewedSurface)?.view?.packedOnFramesThread ?: 0

/** How many batches' meshes the frames' thread joined itself, and how many were joined aside, too many for it. */
internal val ModelSurface.joinedOnFramesThread: Int get() = (this as? ViewedSurface)?.view?.joinedOnFramesThread ?: 0
internal val ModelSurface.joinedAside: Int get() = (this as? ViewedSurface)?.view?.joinedAside ?: 0

/** How the window's surface presents frames: Fifo, or Mailbox where asked for and offered. */
internal val ModelSurface.presentMode: String get() = (this as? ViewedSurface)?.view?.presentMode ?: ""

/** Where presenting on the window's surface stands: what --window-check says when a frame it waited on never came. */
internal val ModelSurface.standing: String get() = (this as? ViewedSurface)?.view?.standing ?: "no view on the window's surface"

internal val ModelSurface.lastRefusal: String? get() = (this as? ViewedSurface)?.view?.lastRefusal

/** A model surface drawn by a [SurfaceView] into pictures the interface shows. */
internal interface ViewedSurface : ModelSurface {
    val view: SurfaceView?
    val presents: Int get() = view?.presents ?: 0
    val warmed: Boolean get() = view?.warmed ?: false

    fun warmUp(smoothing: Smoothing)

    /** Where its frames go and how many reached the screen, for a check to say. */
    fun describe(): String = "$presents presented"
}
