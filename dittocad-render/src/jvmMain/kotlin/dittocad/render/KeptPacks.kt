package dittocad.render

import dittocad.kernel.mesh.BodyMesh
import java.util.WeakHashMap

/**
 * Each body mesh's pack, kept for as long as the mesh is: made ahead on other threads ([prepare]) so the frames' thread
 * only copies them, or on the frames' thread where a mesh it draws was not prepared, which [madeOnUse] counts. A batch's
 * run of them is joined ahead too ([prepareRun]), kept till batches take it; one joined as asked, [joinedOnUse] counts.
 */
class KeptPacks : BodyPacks {
    private val kept = WeakHashMap<BodyMesh, BodyPack>()

    init {
        HeldGeometry.packs(this)
    }

    /** The packs kept now. */
    internal fun held(): List<BodyPack> = synchronized(kept) { kept.values.toList() }
    private val scratch = ThreadLocal.withInitial { OutlineScratch() }

    /** How many packs were made as they were asked for, by a view drawing a mesh none was prepared for. */
    @Volatile var madeOnUse = 0
        private set

    /** Runs joined ahead, each kept till batches of meshes among which it falls take it. Guarded by itself. */
    private val runs = ArrayDeque<BatchRun>()

    /** How many runs were joined on the calling thread as a batch asked for them. */
    @Volatile var joinedOnUse = 0
        private set

    override fun runOf(meshes: List<BodyMesh>): BatchRun = BatchRun.of(meshes, this).also { synchronized(runs) { joinedOnUse++ } }

    override fun runsWithin(meshes: List<BodyMesh>): List<BatchRun> = synchronized(runs) {
        within(meshes).also { taken -> runs.removeAll { run -> taken.any { it === run } } }
    }

    override fun outsideRuns(meshes: List<BodyMesh>): List<BodyMesh> {
        val left = countsOf(meshes)
        synchronized(runs) { within(meshes) }.forEach { run -> left.take(run.meshes) }
        return meshes.filter { mesh -> (left.getValue(mesh) > 0).also { if (it) left[mesh] = left.getValue(mesh) - 1 } }
    }

    /**
     * The kept runs most of whose meshes [meshes] hold, each mesh for one run alone, in the order they were joined. A
     * run's meshes [meshes] lack are held in its batch unshown, as a body that left a batch is: a scene edited while its
     * run was joined takes the run all the same, and joins only what changed.
     */
    private fun within(meshes: List<BodyMesh>): List<BatchRun> {
        val left = countsOf(meshes)
        return runs.filter { run ->
            val shared = countsOf(run.meshes).entries.sumOf { (mesh, count) -> minOf(count, left[mesh] ?: 0) }
            (shared * 2 >= run.meshes.size).also { if (it) left.take(run.meshes) }
        }
    }

    /**
     * Joins [meshes]' packs on the calling thread, made where they are not, for batches to come; the oldest kept goes
     * where more than [KEPT_RUNS] are, as no batch took it while others were joined since.
     */
    fun prepareRun(meshes: List<BodyMesh>) {
        meshes.forEach(::prepare)
        val run = BatchRun.of(meshes, this)
        synchronized(runs) {
            runs.addLast(run)
            while (runs.size > KEPT_RUNS) runs.removeFirst()
        }
    }

    /** The corners and lines of [meshes]' packs made: what joining them copies. */
    fun weightOf(meshes: List<BodyMesh>): Long = synchronized(kept) {
        meshes.sumOf { mesh -> kept[mesh]?.let { it.faces.numVertices.toLong() + it.lines.numInstances } ?: 0L }
    }

    override fun of(mesh: BodyMesh): BodyPack = synchronized(kept) { kept[mesh] } ?: made(mesh).also {
        synchronized(kept) { madeOnUse++ }
    }

    /** Whether [mesh]'s pack is made. */
    fun has(mesh: BodyMesh): Boolean = synchronized(kept) { mesh in kept }

    /** Makes [mesh]'s pack on the calling thread, where it is not made yet. */
    fun prepare(mesh: BodyMesh) {
        if (!has(mesh)) made(mesh)
    }

    private fun made(mesh: BodyMesh): BodyPack = BodyPack.of(mesh, scratch.get()).also { synchronized(kept) { kept[mesh] = it } }
}

/** Runs kept for batches to come: the scene's, and a few joined for scenes after it before it was taken. */
private const val KEPT_RUNS = 4

/** How many times each of these meshes is among them. */
private fun countsOf(meshes: List<BodyMesh>): HashMap<BodyMesh, Int> =
    HashMap<BodyMesh, Int>().also { counts -> meshes.forEach { counts[it] = (counts[it] ?: 0) + 1 } }

/** Takes one of each of [meshes] these counts hold. */
private fun HashMap<BodyMesh, Int>.take(meshes: List<BodyMesh>) = meshes.forEach { mesh ->
    val count = this[mesh] ?: 0
    if (count > 0) this[mesh] = count - 1
}
