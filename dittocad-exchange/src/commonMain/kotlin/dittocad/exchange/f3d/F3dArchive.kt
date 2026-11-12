package dittocad.exchange.f3d

import dittocad.exchange.archive.ArchiveException
import dittocad.exchange.archive.ZipArchive
import dittocad.kernel.math.Transform

/**
 * One solid a Fusion archive gave, placed: its [name], its own STEP file [step] in millimetres, the motion [placing] (in
 * millimetres) that puts it where the design does, and the uses of sub-assemblies it stands [within], from the
 * outermost in, each a key telling it from every other and its name.
 */
class F3dSolid(val name: String, val step: String, val placing: Transform, val within: List<Pair<String, String>>)

/** What a Fusion archive gave: its solids and every loss, said plainly. */
class F3dRead(val solids: List<F3dSolid>, val losses: List<String>)

/**
 * A Fusion 360 archive (.f3d) read: a ZIP of ShapeManager B-rep files (`.smb` in `Breps.BlobParts`, and `.smbh` for
 * bodies with their history) beside Fusion's design data, of which its components' names and placements are read
 * ([F3dDesign]). Each B-rep file of a component's bodies gives its solids, once for every place the design puts the
 * component, each named after it. A B-rep file that holds sheets beside solids is one of Fusion's feature caches (sketch
 * profiles, tool bodies) and is left out, said so; so are sheet bodies everywhere, and the bodies of components the
 * design does not place.
 */
object F3dArchive {
    /** The solids of the archive [bytes], named after [name] where the design names nothing else. */
    fun read(bytes: ByteArray, name: String): F3dRead {
        val archive = ZipArchive(bytes)
        val blobs = archive.entries.filter { it.name.contains(BREPS) && (it.name.endsWith(".smb") || it.name.endsWith(".smbh")) }
            .sortedBy { it.name }
        if (blobs.isEmpty()) throw ArchiveException("$name holds no bodies Fusion stored")
        val design = design(archive)
        val solids = ArrayList<F3dSolid>()
        val losses = ArrayList<String>()
        val counts = IntArray(Left.entries.size)
        blobs.forEachIndexed { n, entry ->
            val file = entry.name.substringAfterLast('/')
            if (design != null && file in design.unplaced) {
                counts[Left.UNPLACED.ordinal]++
                return@forEachIndexed
            }
            val read = try {
                SabStep.solids(SabFile.read(archive.read(entry)), if (blobs.size == 1) name else "$name ${n + 1}")
            } catch (unreadable: ArchiveException) {
                losses += "$file could not be read: ${unreadable.message}"
                return@forEachIndexed
            }
            if (read.sheets > 0 && read.solids.isNotEmpty()) {
                counts[Left.CACHE.ordinal]++
                return@forEachIndexed
            }
            solids += placed(read.solids, design?.placements?.get(file), name)
            counts[Left.SHEET.ordinal] += read.sheets
            losses += read.losses
        }
        Left.entries.forEach { left -> counts[left.ordinal].takeIf { it > 0 }?.let { losses += left.say(it) } }
        losses += if (design == null) NOT_READ else PARTLY_READ
        return F3dRead(solids, losses)
    }

    /** What is left out of an archive, and how to say how much of it was. */
    private enum class Left(val say: (Int) -> String) {
        SHEET({ "$it surface ${if (it == 1) "body was" else "bodies were"} not imported: only volumes are" }),
        CACHE({ "$it of Fusion's feature caches (sketch profiles and tool bodies) were left out" }),
        UNPLACED({ "the bodies of $it ${if (it == 1) "component" else "components"} the design does not place were left out" }),
    }

    /** [solids] once for each of [places], named after their component; where the design does not place them, as they stand. */
    private fun placed(solids: List<SabSolid>, places: List<F3dPlacement>?, archive: String): List<F3dSolid> {
        if (places == null) return solids.map { F3dSolid(it.name, it.step, Transform.IDENTITY, emptyList()) }
        return places.flatMap { place ->
            val component = place.path.lastOrNull()?.second ?: archive
            val placing = place.placing.let { Transform(it.row0, it.row1, it.row2, it.translation * SabStep.CENTIMETRE) }
            solids.mapIndexed { k, solid ->
                F3dSolid(if (solids.size == 1) component else "$component ${k + 1}", solid.step, placing, place.path.dropLast(1))
            }
        }
    }

    /** The design the archive describes, where it can be read. */
    private fun design(archive: ZipArchive): F3dDesign? {
        val meta = archive.entries.firstOrNull { e -> e.name.endsWith(META) && DESIGN.any { e.name.contains(it) } } ?: return null
        val bulk = archive[meta.name.removeSuffix(META) + BULK] ?: return null
        // A design that cannot be read leaves the bodies where they stand, and the notice says the design was not read.
        return runCatching { F3dDesign.read(archive.read(meta), archive.read(bulk)) }.getOrNull()
    }

    /** What Fusion's design data holds that is not read, where none of it could be. */
    const val NOT_READ =
        "Fusion's design data was not read: component names, where each occurrence is placed, the timeline, sketches, " +
            "parameters, joints and appearances. Each body stands where its component puts it, named after the file"

    /** What Fusion's design data holds that is not read, where its components and their places are. */
    const val PARTLY_READ =
        "Of Fusion's design data, its components' names and places are read; its timeline, sketches, parameters, joints and " +
            "appearances are not, and each body is named after its component"

    private const val BREPS = "Breps.BlobParts/"
    private const val META = "MetaStream.dat"
    private const val BULK = "BulkStream.dat"
    private val DESIGN = listOf("/Design", "/FusionDesignSegment")
}
