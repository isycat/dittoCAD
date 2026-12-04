package dittocad.exchange.mesh

/**
 * Wavefront OBJ: text, each volume an object of its own (`o`) with its points (`v`) and triangles (`f`, counted from 1
 * across the file). OBJ has no units; its first lines say the unit the numbers count in and how finely the triangles
 * were made.
 */
object ObjExport {
    /** The file for [meshes] of the part [name], meshed as fine as [fineness], its numbers in [unit]. */
    fun write(name: String, meshes: List<SolidMesh>, fineness: MeshFineness, unit: MeshUnit = MeshUnit.MILLIMETRE): ByteArray =
        buildString {
            val scale = 1.0 / unit.millimetres
            appendLine("# dittoCAD $name")
            appendLine("# ${unit.plural}, ${fineness.said}")
            var first = 1
            meshes.forEach { mesh ->
                appendLine("o ${mesh.name.replace('\n', ' ')}")
                // Its points read once: a mesh kept on a shelf reads them back at each ask ([MeshShelf]).
                val points = mesh.points
                points.forEach { appendLine("v ${it.x * scale} ${it.y * scale} ${it.z * scale}") }
                val triangles = mesh.triangles()
                for (t in triangles.indices step CORNERS) {
                    appendLine("f ${first + triangles[t]} ${first + triangles[t + 1]} ${first + triangles[t + 2]}")
                }
                first += points.size
            }
        }.encodeToByteArray()
}
