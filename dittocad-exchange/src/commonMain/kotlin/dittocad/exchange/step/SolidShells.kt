package dittocad.exchange.step

import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.DroppedException
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.locate
import dittocad.numbers.Message

/** An [outer] shell that bounds material, and the [voids] hollowed out of that material, each a shell of its own. */
internal class SolidShells(val outer: List<Face>, val voids: List<List<Face>>) {
    companion object {
        /**
         * [body]'s shells as the solids they bound, every shell in exactly one of them, each shell's faces in the body's
         * own order. A void goes to the innermost shell it lies inside, as a hollow in a block that itself lies loose in a
         * larger hollow. One that lies inside none is named with [name], never left out: without it the solid would be
         * written full.
         */
        fun of(body: Body, name: String, tolerance: Tolerance): List<SolidShells> {
            // A reader builds the same body from faces in the same order, face for face.
            val order = body.faces.withIndex().associate { (index, face) -> face to index }
            val shells = body.shells.map { shell -> shell.sortedBy(order::getValue) }
            if (shells.size == 1) return listOf(SolidShells(shells.single(), emptyList()))
            // Each shell that bounds material is an outer one, told by its volume.
            val volumes = shells.associateWith { MassProperties.of(Body(it)).volume }
            val (outer, voids) = shells.partition { volumes.getValue(it) > 0.0 }
            val innermostFirst = outer.sortedBy(volumes::getValue).map { it to Body(it) }
            val homes = voids.groupBy { void ->
                innermostFirst.firstOrNull { (_, around) -> around.holds(void, tolerance) }?.first ?: throw unplaced(void, name)
            }
            return outer.map { SolidShells(it, homes[it].orEmpty()) }
        }

        /** [parted], the solids of [body], as one: all that bounds material a single shell, its faces in the body's own order. */
        fun together(body: Body, parted: List<SolidShells>): SolidShells {
            val outer = parted.flatMapTo(LinkedHashSet()) { it.outer }
            return parted.singleOrNull() ?: SolidShells(body.faces.filter { it in outer }, parted.flatMap { it.voids })
        }

        /**
         * Whether [void] lies inside this solid. A void may touch the shell around it at corners and along edges, and a
         * point there says nothing: the first of its points that lies clear of the shell tells.
         */
        private fun Body.holds(void: List<Face>, tolerance: Tolerance): Boolean =
            pointsOn(void).firstNotNullOfOrNull { at -> placed(at, tolerance).takeIf { it != Containment.BOUNDARY } } == Containment.INSIDE

        /** Where [at] lies, or null where that cannot be told, as where every ray from it grazes an edge. */
        private fun Body.placed(at: Vec3, tolerance: Tolerance): Containment? =
            runCatching { locate(at, tolerance) }.onFailure { if (it is DroppedException) throw it }.getOrNull()

        /** Points of [void]: its corners, then points inside its faces. A whole face, as a ball's, has no corner. */
        private fun pointsOn(void: List<Face>): Sequence<Vec3> = void.asSequence().flatMap { face ->
            face.edges.map { it.startVertex.position }
        }.distinct() + void.asSequence().flatMap { face ->
            if (face.edges.isEmpty()) listOf(face.surface.point(Vec2(0.0, 0.0))) else face.interiorPoints()
        }

        private fun unplaced(void: List<Face>, name: String): StepException {
            val at = pointsOn(void).first()
            return StepException(
                Message.say(
                    "$name cannot be written as STEP: its hollow at {} lies inside none of its outer walls, and the file would " +
                        "lose it. Check the walls there, or undo the change that made the hollow",
                    Message.Size.Point(at.x, at.y, at.z),
                ),
            )
        }
    }
}
