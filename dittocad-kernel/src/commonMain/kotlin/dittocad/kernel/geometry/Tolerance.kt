package dittocad.kernel.geometry

/**
 * The model resolution: two points closer than [linear] millimetres are one point, and two directions closer than
 * [angular] radians are one direction. Coincidence of larger entities is always tested on their extents in [linear]
 * terms, so a result does not depend on how far from the origin the model sits.
 *
 * [beside] is how far the edges near the faces an edit changes stray from their faces, in millimetres, where an edit is
 * worked on: a solid whose loosest edges lie elsewhere is worked on there at the accuracy it keeps there. It is null
 * where no edit said.
 */
data class Tolerance(val linear: Double = 1e-7, val angular: Double = 1e-10, val beside: Double? = null) {
    /** This without what an edit says of the solid it works on, for what is read of a face alike whatever edit asks. */
    internal val apartFromEdit: Tolerance get() = if (beside == null) this else copy(beside = null)

    companion object {
        val DEFAULT = Tolerance()
    }
}
