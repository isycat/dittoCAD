package dittocad.viewport

/**
 * The steps of work one object has done: faces numbered, triangles a ray was tested against, candidates weighed. Each
 * object counts its own, so tests can guard how the work grows with the part, which no machine's speed or load
 * changes. Counting is one addition; uses on several threads at once may lose a count, never anything else.
 */
class Work {
    var count: Long = 0L
        private set

    fun add(steps: Int = 1) {
        count += steps
    }
}
