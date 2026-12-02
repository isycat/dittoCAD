package dittocad.render

import dittocad.kernel.mesh.BodyMesh
import java.util.Collections
import java.util.WeakHashMap

/**
 * Runs of body meshes worked out ahead on other threads ([prepareRun]), each kept till batches of meshes among which
 * it falls take it, at most [kept] at a time: the frames' thread then only uploads them. A run worked out as a batch
 * asked for it is counted ([joinedOnUse]), as is a body drawn alone worked out as it is drawn ([madeOnUse]). Nothing of
 * a mesh is kept once its batch has its run: the GPU holds it alone.
 */
class RunsAhead(private val kept: Int = 1) : BodyPacks {
    private val scratch = ThreadLocal.withInitial { OutlineScratch() }

    /** The meshes a run was worked out for ahead, held by nothing here. Guarded by itself. */
    private val madeAhead: MutableSet<BodyMesh> = Collections.newSetFromMap(WeakHashMap())

    /** How many bodies drawn alone were worked out as they were drawn. */
    @Volatile var madeOnUse = 0
        private set

    /** Runs worked out ahead, each kept till batches of meshes among which it falls take it. Guarded by itself. */
    private val runs = ArrayDeque<BatchRun>()

    /** How many runs were worked out on the calling thread as a batch asked for them. */
    @Volatile var joinedOnUse = 0
        private set

    init {
        HeldGeometry.runs(this)
    }

    /** The runs kept now, waiting for their batches. */
    internal fun held(): List<BatchRun> = synchronized(runs) { runs.toList() }

    override fun packOf(mesh: BodyMesh): BodyPack = BodyPack.of(mesh, scratch.get()).also { synchronized(runs) { madeOnUse++ } }

    override fun runOf(meshes: List<BodyMesh>): BatchRun =
        BatchRun.of(meshes, scratch.get(), mostLines).also { synchronized(runs) { joinedOnUse++ } }

    override fun runsWithin(meshes: List<BodyMesh>): List<BatchRun> = synchronized(runs) {
        within(meshes).also { taken -> runs.removeAll { run -> taken.any { it === run } } }
    }

    override fun outsideRuns(meshes: List<BodyMesh>): List<BodyMesh> {
        val left = countsOf(meshes)
        synchronized(runs) { within(meshes) }.forEach { run -> left.take(run.meshes) }
        return meshes.filter { mesh -> (left.getValue(mesh) > 0).also { if (it) left[mesh] = left.getValue(mesh) - 1 } }
    }

    /**
     * The kept runs most of whose meshes [meshes] hold, each mesh for one run alone, in the order they were made. A run's
     * meshes [meshes] lack are held in its batch unshown, as a body that left a batch is: a scene edited while its run was
     * made takes the run all the same, and works out only what changed.
     */
    private fun within(meshes: List<BodyMesh>): List<BatchRun> {
        val left = countsOf(meshes)
        return runs.filter { run ->
            val shared = countsOf(run.meshes).entries.sumOf { (mesh, count) -> minOf(count, left[mesh] ?: 0) }
            (shared * 2 >= run.meshes.size).also { if (it) left.take(run.meshes) }
        }
    }

    /**
     * Works out [meshes]' run on the calling thread, for batches to come; the oldest kept goes where more than [kept]
     * are, as no batch took it while others were made since.
     */
    fun prepareRun(meshes: List<BodyMesh>) {
        val run = BatchRun.of(meshes, scratch.get(), mostLines)
        synchronized(madeAhead) { madeAhead += meshes }
        synchronized(runs) {
            runs.addLast(run)
            while (runs.size > kept) runs.removeFirst()
        }
    }

    /** Whether a run was worked out ahead for [mesh]. */
    fun has(mesh: BodyMesh): Boolean = synchronized(madeAhead) { mesh in madeAhead }
}

/** What working out [meshes] on the GPU's terms takes: their corners and triangles. */
internal fun weightOf(meshes: List<BodyMesh>): Long =
    meshes.sumOf { mesh -> mesh.faces.sumOf { it.positions.size.toLong() + it.triangles.size / TRIANGLE_CORNERS } }

/** How many times each of these meshes is among them. */
private fun countsOf(meshes: List<BodyMesh>): HashMap<BodyMesh, Int> =
    HashMap<BodyMesh, Int>().also { counts -> meshes.forEach { counts[it] = (counts[it] ?: 0) + 1 } }

/** Takes one of each of [meshes] these counts hold. */
private fun HashMap<BodyMesh, Int>.take(meshes: List<BodyMesh>) = meshes.forEach { mesh ->
    val count = this[mesh] ?: 0
    if (count > 0) this[mesh] = count - 1
}
