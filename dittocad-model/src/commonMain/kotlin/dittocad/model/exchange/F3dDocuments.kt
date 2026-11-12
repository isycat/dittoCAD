package dittocad.model.exchange

import dittocad.exchange.f3d.F3dArchive
import dittocad.exchange.f3d.F3dRead
import dittocad.exchange.step.AssemblyUse
import dittocad.exchange.step.SolidUse
import dittocad.model.document.Document

/**
 * Fusion 360 archives (.f3d) opened as documents: each solid Fusion stored a volume of its own, imported as a STEP solid
 * is ([F3dArchive]), where the design places it, held together in an element named after the file and each use of a
 * sub-assembly in an element of its own; and what the archive holds that was not read, said in the notice, never left to
 * be found later.
 */
object F3dDocuments {
    /** The document the archive [bytes], read as [file], opens as. */
    fun read(bytes: ByteArray, file: String): OpenedStep = of(F3dArchive.read(bytes, file.substringBeforeLast('.')), file)

    /** The document of [read], the archive read as [file]. */
    internal fun of(read: F3dRead, file: String): OpenedStep {
        val name = file.substringBeforeLast('.')
        val uses = read.solids.map { solid ->
            SolidUse(solid.name, solid.step, solid.placing, solid.within.map { (key, n) -> AssemblyUse(key, n) })
        }
        val part = StepDocuments.partOf(uses, file, name)
        val notice =
            "$file opened as ${uses.size} ${if (uses.size == 1) "volume" else "volumes"} of Fusion's: " + read.losses.joinToString("; ")
        return OpenedStep(Document.of(part), notice)
    }
}
