// It checks solids where they stand ([InPart]).
// It checks where bodies are drawn from where they stand.
@file:OptIn(MeshPlacing::class, InPart::class)

package dittocad.desktop

import dittocad.exchange.fileText
import dittocad.exchange.step.StepImport
import dittocad.kernel.Tasks
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.transformed
import dittocad.ui.Session
import dittocad.ui.colliding
import dittocad.ui.viewFrame
import dittocad.viewport.InPart
import dittocad.viewport.MeshPlacing
import java.io.File

internal const val STANDS_AS_FILED = "stands-as-filed"

/** How far, in millimetres, a corner of a drawn box may lie from the file's. */
private const val FILED_NEAR = 1e-6

/** How long the opened file may take to draw every solid it has. */
private const val ALL_DRAWN_SECONDS = 300L

/** The file's solids read side by side, as the app reads them. */
private object SideBySide : Tasks {
    override fun <T> all(work: List<() -> T>): List<T> = work.parallelStream().map { it() }.toList()
}

/**
 * `stands-as-filed`: the file opened by the run, an assembly looked at whole, is drawn where the file places it, and the
 * view opens upright. The model is drawn from where the view stands ([viewFrame]): each body the window draws (collision
 * bodies left out), carried by that frame into the world, is matched one to one to a solid [StepImport] reads from the
 * whole file, in world coordinates, whose bounding box lies within [FILED_NEAR] of its own, and the union of the boxes
 * lies within [FILED_NEAR] of the union of the file's. The camera's turn is the view frame's turn undone, so the world's
 * vertical is up. Support Wabeco opened upside down and the RC buggy's front suspension tilted while the view opened
 * knowing nothing of how the first part is turned (AssemblyStandsAsFiledTest checks the same on a made-up file).
 */
internal fun UiRun.standsAsFiled(session: Session): String {
    val filed = step("reading the file's solids", ALL_DRAWN_SECONDS) {
        StepImport.read(fileText(File(file).readBytes()), tasks = SideBySide).map { it.body.bounds }
    }
    val inPart = step("reading the view") { session.view.inPart }
    if (inPart) fail("$name: the assembly does not open looked at whole")
    val (turn, upright) = step("reading the view's turn") {
        session.view.camera.turn to session.viewFrame().inverse().copy(translation = Vec3.ZERO)
    }
    if (!turn.isNear(upright)) fail("$name: the view opens turned $turn, not upright, $upright")
    fun drawn(): List<Aabb> {
        val frame = session.viewFrame()
        return session.view.drawing.scene.bodies.filterNot { colliding(it.id) }
            .map { drawn -> drawn.body.transformed(drawn.placement?.let(frame::after) ?: frame).bounds }
    }
    if (!settles("every solid of the file drawn", ALL_DRAWN_SECONDS) { drawn().size >= filed.size }) {
        fail("$name: ${step("counting") { drawn().size }} bodies drawn of the file's ${filed.size}")
    }
    val boxes = step("reading the drawn bodies") { drawn() }
    if (boxes.size != filed.size) fail("$name: ${boxes.size} bodies drawn of the file's ${filed.size}")
    // Each solid of the file takes the nearest drawn box not yet taken; the worst of those is the mismatch.
    val left = boxes.toMutableList()
    var worst = 0.0
    var worstBox: Aabb? = null
    filed.forEach { box ->
        val nearest = left.minBy { it.apart(box) }
        left.remove(nearest)
        if (nearest.apart(box) >= worst) {
            worst = nearest.apart(box)
            worstBox = box
        }
    }
    val whole = boxes.reduce(Aabb::union).apart(filed.reduce(Aabb::union))
    val said = "${filed.size} solids, worst box ${"%.3g".format(worst)} mm off, the whole ${"%.3g".format(whole)} mm off, turn upright"
    println("UI check: $name stands as filed: $said")
    if (worst > FILED_NEAR) fail("$name: the file's solid at $worstBox is drawn ${"%.6g".format(worst)} mm away")
    if (whole > FILED_NEAR) fail("$name: the whole is drawn ${"%.6g".format(whole)} mm from where the file places it")
    return "stands as filed: $said"
}

/** Whether [this] carries each axis's unit point within [FILED_NEAR] of where [other] does. */
private fun Transform.isNear(other: Transform) = listOf(Vec3.X, Vec3.Y, Vec3.Z).all { point(it).distanceTo(other.point(it)) <= FILED_NEAR }

/** How far apart two boxes are: the farther of their two pairs of corners. */
private fun Aabb.apart(other: Aabb): Double = maxOf(min.distanceTo(other.min), max.distanceTo(other.max))
