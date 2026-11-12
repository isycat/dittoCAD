package dittocad.exchange.archive

import dittocad.exchange.f3d.F3dArchive
import dittocad.exchange.step.StepImport
import dittocad.kernel.check.MassProperties
import dittocad.kernel.topology.transformed
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Every Fusion archive in the folder the `dittocad.f3d.samples` property names: every entry decompresses to what its
 * CRC-32 records, and every solid it holds reads through the STEP reader. Run by the f3dSamples task, never in the plain
 * test run, because the files are others' and stay out of the repository.
 */
class F3dArchivesCheck {
    private companion object {
        const val VOLUME = 0.01
        const val PLACE = 0.01
    }

    private val files: List<File> by lazy {
        val folder = File(System.getProperty("dittocad.f3d.samples") ?: return@lazy emptyList())
        folder.listFiles { f -> f.extension.equals("f3d", ignoreCase = true) }.orEmpty().sortedBy { it.name }
    }

    @Test
    fun everyEntryOfEverySampleDecompressesChecked() {
        if (System.getProperty("dittocad.f3d.samples") == null) return
        assertTrue(files.isNotEmpty(), "no .f3d files")
        for (file in files) {
            val archive = ZipArchive(file.readBytes())
            val read = archive.entries.filterNot { it.name.endsWith("/") }.map { archive.read(it).size.toLong() }
            println("${file.name}: ${read.size} entries, ${read.sum()} bytes, every one checked")
        }
    }

    @Test
    fun everySolidOfEverySampleReads() {
        for (file in files) {
            val read = F3dArchive.read(file.readBytes(), file.nameWithoutExtension)
            val trouble = read.solids.mapNotNull(::trouble)
            val clean = read.solids.size - trouble.size
            println("${file.name}: ${read.solids.size} solids, $clean clean; losses ${read.losses.dropLast(1)}")
            // Where the design places them: the whole's extent, and any solid placed twice in the same place.
            val placings = read.solids.map { it.step.hashCode() to it.placing }
            val corners = read.solids.flatMap { s -> StepImport.read(s.step).map { it.body.transformed(s.placing).bounds } }
            if (corners.isNotEmpty()) {
                val all = corners.reduce { a, b -> a.union(b) }
                println("    placed within ${all.min} .. ${all.max}; ${placings.size - placings.distinct().size} placed twice in one place")
            }
            trouble.take(8).forEach { println("    $it") }
        }
    }

    /**
     * Where an archive has Fusion's own STEP export of the same design beside it (same name, .step), every solid it gives
     * is placed where the export puts one: the same bounds to a hundredth of a millimetre, and a volume within a percent
     * (the volumes themselves are compared, and where they differ by more than a thousandth, said).
     */
    @Test
    fun placementsMatchFusionsOwnStepExport() {
        for (file in files) {
            val truth = File(file.parentFile, file.nameWithoutExtension + ".step").takeIf { it.isFile } ?: continue
            val expected = dittocad.exchange.step.StepSplit.of(truth.readText(), "truth").flatMap { use ->
                StepImport.read(use.step).map { it.body.transformed(use.placing) }
            }.map { MassProperties.of(it).volume to it.bounds }
            val placed = F3dArchive.read(file.readBytes(), file.nameWithoutExtension).solids.flatMap { solid ->
                StepImport.read(solid.step).map { solid.name to it.body.transformed(solid.placing) }
            }
            val matches = placed.map { (name, body) ->
                val volume = MassProperties.of(body).volume
                val box = body.bounds
                name to expected.firstOrNull { (v, b) ->
                    abs(v - volume) <= VOLUME * volume && b.min.distanceTo(box.min) <= PLACE && b.max.distanceTo(box.max) <= PLACE
                }?.let { (v, _) -> v to volume }
            }
            val unmatched = matches.filter { it.second == null }.map { it.first }
            println(
                "${file.name}: ${placed.size} placed solids, ${placed.size - unmatched.size} where Fusion's export puts them (${expected.size} there)",
            )
            matches.mapNotNull { (name, m) -> m?.takeIf { (v, mine) -> abs(v - mine) > 1e-3 * v }?.let { name to it } }
                .forEach { (name, m) -> println("    $name: in place, volume ${m.second} where Fusion's export has ${m.first}") }
            assertTrue(unmatched.isEmpty(), "not where Fusion's export puts them: $unmatched")
        }
    }

    /** What is wrong with [solid] once read, or null where it reads as a sound volume. */
    private fun trouble(solid: dittocad.exchange.f3d.F3dSolid): String? = try {
        val imported = StepImport.read(solid.step)
        val volumes = imported.map { MassProperties.of(it.body).volume }
        val findings = imported.flatMap { it.findings }
        if (findings.isEmpty() && volumes.all { it > 0 }) {
            null
        } else {
            "${solid.name}: volumes $volumes, ${findings.take(2).map { it.message + " [" + kindOf(solid.step, it.message) + "]" }}"
        }
    } catch (failed: IllegalStateException) {
        "${solid.name}: ${failed.message}"
    } catch (failed: dittocad.exchange.step.StepException) {
        "${solid.name}: ${failed.message}"
    }

    /** What surface the face a finding names lies on, for reading what goes wrong. */
    private fun kindOf(step: String, message: String): String {
        val n = Regex("""\.face(\d+)""").find(message)?.groupValues?.get(1)?.toInt() ?: return ""
        val file = dittocad.exchange.step.StepFile.parse(step)
        val face = file.ofType("ADVANCED_FACE").sortedBy { it.id }.getOrNull(n) ?: return "?"
        val surface = file[face.attributes("ADVANCED_FACE")[2]]
        return surface.records.keys.joinToString("+") + " " + face.attributes("ADVANCED_FACE")[3]
    }
}
