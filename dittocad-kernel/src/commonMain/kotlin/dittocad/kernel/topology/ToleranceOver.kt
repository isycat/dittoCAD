package dittocad.kernel.topology

import dittocad.kernel.geometry.Tolerance

/**
 * How far a solid's edges may stray from its faces and still be taken as lying on them, in millimetres: a micron, the
 * finest size dittoCAD keeps and shows. A system that fits an edge where two surfaces meet keeps well within it.
 */
const val LOOSEST_FIT = 1e-3

/** A gap is gauged at a few points of each edge: between them, and where an edge is cut, it may be this many times as wide. */
internal const val FIT_MARGIN = 2.0

/**
 * The resolution to work on [bodies] at: this one, or coarser where their own edges stray further from their faces
 * than it allows, as a file's do, so that what the file took for one point is one point. A solid that keeps to this
 * resolution is worked on at it, however nearly it fills it. A solid with an edge beyond [LOOSEST_FIT] is worked on
 * as it is asked, each such edge held as loosely as it lies ([Body.looseness]).
 */
fun Tolerance.over(vararg bodies: Body): Tolerance {
    val fit = bodies.maxOf { it.fit }
    return if (fit > linear && fit <= LOOSEST_FIT) copy(linear = fit * FIT_MARGIN) else this
}

/**
 * The resolution two or more solids meet at: as [over], but a solid with an edge beyond [LOOSEST_FIT] is taken at the
 * accuracy the rest of it holds to ([Body.heldFit]). Within a solid such an edge is held as loosely as it lies, but
 * faces of different solids share no edge to hold them: a file's parts seated one in another are placed no closer than
 * their writer made each part, so what that accuracy takes for touching touches. Directions coarsen with lengths, so
 * that two that part by no more than the resolution across the model stay one.
 */
fun Tolerance.meeting(vararg bodies: Body): Tolerance {
    val fit = bodies.maxOf { it.heldFit }
    val worked = fit * FIT_MARGIN
    return if (fit > linear) copy(linear = worked, angular = angular * (worked / linear)) else this
}
