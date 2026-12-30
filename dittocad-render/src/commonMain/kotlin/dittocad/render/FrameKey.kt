package dittocad.render

import dittocad.viewport.GridLines
import dittocad.viewport.Look
import dittocad.viewport.ModelFrame
import dittocad.viewport.Scene

/**
 * What a frame is drawn for: the same scene, look and sheets, a grid that draws the same, equal hidden layers, camera,
 * size and background draw the same frame.
 */
class FrameKey(frame: ModelFrame) {
    private val scene = frame.scene
    private val look = frame.look
    private val sheets = frame.sheets
    private val framing = frame.framing
    private val background = frame.backdrop.background
    private val grid = frame.backdrop.grid
    private val hidden = frame.hidden
    private val smoothing = frame.smoothing
    private val gizmo = frame.gizmo
    private val bloom = frame.bloom

    /** What the frame is a view of ([ModelFrame.owner]). */
    val owner = frame.owner

    override fun equals(other: Any?) = other is FrameKey && other.scene === scene && other.look === look && other.sheets == sheets &&
        other.framing == framing && other.background == background && sameGrid(other.grid, grid) &&
        other.hidden == hidden && other.smoothing == smoothing && other.owner === owner && other.gizmo == gizmo && other.bloom == bloom

    override fun hashCode() = framing.hashCode()

    /** A grid is made for every window frame: two that draw the same are the same, as are two absent ones. */
    private fun sameGrid(a: GridLines?, b: GridLines?) = a === b || (a != null && a.drawsAs(b))
}

/** This frame with nothing of its model in it: its backdrop alone, as its view frames it, for its owner. */
fun ModelFrame.emptied() = ModelFrame(
    Scene(emptyList()),
    emptyList(),
    Look(listOf(null), look.edges, look.lineWidth),
    framing,
    backdrop,
    emptyList(),
    smoothing,
    owner,
    viewFrame = viewFrame,
)
