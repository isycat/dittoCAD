package dittocad.model.exchange

import dittocad.exchange.archive.PackedText
import dittocad.exchange.f3d.F3dArchive
import dittocad.exchange.f3d.F3dRead
import dittocad.exchange.step.AssemblyUse
import dittocad.exchange.step.SolidUse
import dittocad.model.document.Document

/**
 * Fusion 360 archives (.f3d) opened as documents: each solid Fusion stored a volume of its own, imported as a STEP solid
 * is ([F3dArchive]), where the design places it; each component a part, each one placed again a linked instance of it,
 * and each component holding components an assembly, as a STEP assembly opens ([assemblyOf]); and what the archive holds
 * that was not read, said in the notice, never left to be found later.
 */
object F3dDocuments {
    /** The document the archive [bytes], read as [file], opens as. */
    fun read(bytes: ByteArray, file: String): OpenedStep = of(F3dArchive.read(bytes, file.substringBeforeLast('.')), file)

    /** The document of [read], the archive read as [file]. */
    internal fun of(read: F3dRead, file: String): OpenedStep {
        val name = file.substringBeforeLast('.')
        // Each component placed is a use of a product, as a STEP file's: its bodies one part, the same bodies placed again
        // an instance of it; the components it stands in, assemblies.
        val products = read.solids.map { it.step }.distinct().withIndex().associate { (index, step) -> step to index + 1 }
        // Each product's text packed once, held by every use of it.
        val packed = products.keys.associateWith { PackedText.of(it) }
        val uses = read.solids.map { solid ->
            val within = solid.within.map { (key, n) -> AssemblyUse(key, n) }
            SolidUse(
                solid.name,
                solid.step,
                solid.placing,
                within.dropLast(1),
                products.getValue(solid.step),
                within.lastOrNull()?.key.orEmpty(),
                packed.getValue(solid.step),
            )
        }
        val notice =
            "$file opened as ${uses.size} ${if (uses.size == 1) "volume" else "volumes"} of Fusion's: " + read.losses.joinToString("; ")
        return OpenedStep(assemblyOf(uses, file) ?: Document.of(StepDocuments.partOf(uses, file, name)), notice)
    }
}
