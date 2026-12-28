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
 *
 * An edit is worked on at the accuracy the edges near the faces it changes keep ([Tolerance.beside]), where that is
 * finer: the loosest edge of the solid may lie far from it, and the edges it makes are as true as those round them.
 */
fun Tolerance.over(vararg bodies: Body): Tolerance {
    val fit = bodies.maxOf { it.fit }
    if (fit > LOOSEST_FIT) return this
    noteBesideHeld(this, fit)
    val held = minOf(fit, beside ?: fit)
    return if (held > linear) copy(linear = held * FIT_MARGIN) else this
}

/**
 * The resolution two or more solids meet at: as [over], but a solid with an edge beyond [LOOSEST_FIT] is taken at the
 * accuracy the rest of it holds to ([Body.heldFit]). Within a solid such an edge is held as loosely as it lies, but
 * faces of different solids share no edge to hold them: a file's parts seated one in another are placed no closer than
 * their writer made each part, so what that accuracy takes for touching touches. Directions coarsen with lengths, so
 * that two that part by no more than the resolution across the model stay one. An edit's own solid is taken at the accuracy
 * it keeps near the faces that change ([Tolerance.beside]).
 */
fun Tolerance.meeting(vararg bodies: Body): Tolerance {
    val fit = bodies.maxOf { body ->
        val held = if (body.fit > LOOSEST_FIT) body.heldFit else body.fit
        noteBesideHeld(this, held)
        minOf(held, beside ?: held)
    }
    val worked = fit * FIT_MARGIN
    return if (fit > linear) copy(linear = worked, angular = angular * (worked / linear)) else this
}

/**
 * The accuracy [body] holds to all over but at its edges beyond [LOOSEST_FIT]: as [over], and for a solid with such an edge
 * that of its other edges ([Body.heldFit]), so one edge laid loosely leaves no joint elsewhere asked for more than its file gives.
 */
internal fun Tolerance.heldOn(body: Body): Tolerance = if (body.heldFit > linear) copy(linear = body.heldFit * FIT_MARGIN) else this
