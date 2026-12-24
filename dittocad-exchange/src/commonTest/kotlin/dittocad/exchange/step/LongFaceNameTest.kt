package dittocad.exchange.step

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals

/** A face cut over and over is called after every cut, longer than other programs read: it is written by a short name. */
class LongFaceNameTest {
    @Test
    fun onlyAPieceOfAPieceIsWrittenByAShortName() {
        val box = Solids.box(Vec3(1.0, 2.0, 3.0), "box").orThrow()
        val names = box.faces.map { it.name.value }
        val long = names.take(2).map { "$it~[a~[b]]" } + "${names[2]}~[a,b]"
        val body = Body(
            box.faces.mapIndexed { i, face ->
                Face(face.surface, face.forward, face.loops, FaceName(long.getOrElse(i) { names[i] }), face.origins)
            },
        )
        val file = StepFile.parse(StepExport.write("box", listOf(StepSolid("box", body)), "2026-12-24T00:00:00"))
        val written = file.ofType("ADVANCED_FACE").map { it.attributes()[0].text() }
        assertEquals((listOf("${names[0]}~[1]", "${names[1]}~[2]", long[2]) + names.drop(long.size)).toSet(), written.toSet())
    }
}
