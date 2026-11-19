package dittocad.exchange.mesh

/**
 * 3MF (3MF Consortium core specification): a package of the model's XML in the [MeshUnit] asked for, each volume an
 * object of its own with its points and triangles, named for it and in its colour where it has one (a base material
 * of its own, the colour a slicer shows it in). Volumes of one group, a part, are the components of one object named for
 * the part, as slicers take one object of several volumes; that object, or a volume of no group, is built once at its
 * place. Its metadata say what wrote it, when, and how finely the triangles were made.
 */
object ThreeMfExport {
    /** The package for [meshes] of the part [name], meshed as fine as [fineness], in [unit], stamped [timestamp] (ISO 8601). */
    fun write(
        name: String,
        meshes: List<SolidMesh>,
        fineness: MeshFineness,
        timestamp: String,
        unit: MeshUnit = MeshUnit.MILLIMETRE,
    ): ByteArray = Zip.stored(
        listOf(
            "[Content_Types].xml" to CONTENT_TYPES,
            "_rels/.rels" to RELATIONSHIPS,
            "3D/3dmodel.model" to model(name, meshes, fineness, timestamp, unit),
        ).map { (path, text) -> path to text.encodeToByteArray() },
    )

    private fun model(name: String, meshes: List<SolidMesh>, fineness: MeshFineness, timestamp: String, unit: MeshUnit) = buildString {
        val scale = 1.0 / unit.millimetres
        appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        appendLine("""<model unit="${unit.threeMf}" xml:lang="en-US" xmlns="http://schemas.microsoft.com/3dmanufacturing/core/2015/02">""")
        appendLine("""  <metadata name="Title">${escaped(name)}</metadata>""")
        appendLine("""  <metadata name="Application">dittoCAD</metadata>""")
        appendLine("""  <metadata name="CreationDate">${escaped(timestamp)}</metadata>""")
        appendLine("""  <metadata name="Description">Meshed ${fineness.said}</metadata>""")
        appendLine("""  <resources>""")
        val colours = meshes.mapNotNull { it.colour }.distinct()
        if (colours.isNotEmpty()) {
            appendLine("""    <basematerials id="$MATERIALS">""")
            colours.forEach { appendLine("""      <base name="${it.hex}" displaycolor="${it.hex.uppercase()}FF"/>""") }
            appendLine("""    </basematerials>""")
        }
        // The volumes are objects first, numbered after the materials; then each group's object, of its volumes.
        val idOf = meshes.indices.associateWith { it + MATERIALS + 1 }
        meshes.forEachIndexed { index, mesh ->
            val painted = mesh.colour?.let { """ pid="$MATERIALS" pindex="${colours.indexOf(it)}"""" }.orEmpty()
            appendLine("""    <object id="${idOf.getValue(index)}" type="model" name="${escaped(mesh.name)}"$painted>""")
            appendLine("""      <mesh>""")
            appendLine("""        <vertices>""")
            mesh.points.forEach { point ->
                val (x, y, z) = Triple(point.x * scale, point.y * scale, point.z * scale)
                appendLine("""          <vertex x="$x" y="$y" z="$z"/>""")
            }
            appendLine("""        </vertices>""")
            appendLine("""        <triangles>""")
            for (t in mesh.triangles.indices step CORNERS) {
                val (a, b, c) = Triple(mesh.triangles[t], mesh.triangles[t + 1], mesh.triangles[t + 2])
                appendLine("""          <triangle v1="$a" v2="$b" v3="$c"/>""")
            }
            appendLine("""        </triangles>""")
            appendLine("""      </mesh>""")
            appendLine("""    </object>""")
        }
        var next = meshes.size + MATERIALS + 1
        val built = meshes.indices.groupBy { meshes[it].group }.flatMap { (group, members) ->
            if (group == null) return@flatMap members.map(idOf::getValue)
            val id = next++
            appendLine("""    <object id="$id" type="model" name="${escaped(group)}">""")
            appendLine("""      <components>""")
            members.forEach { appendLine("""        <component objectid="${idOf.getValue(it)}"/>""") }
            appendLine("""      </components>""")
            appendLine("""    </object>""")
            listOf(id)
        }
        appendLine("""  </resources>""")
        appendLine("""  <build>""")
        built.forEach { appendLine("""    <item objectid="$it"/>""") }
        appendLine("""  </build>""")
        appendLine("""</model>""")
    }

    private fun escaped(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private const val CORNERS = 3

    // The id of the base materials the volumes' colours are drawn from.
    private const val MATERIALS = 1

    private const val CONTENT_TYPES = """<?xml version="1.0" encoding="UTF-8"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="model" ContentType="application/vnd.ms-package.3dmanufacturing-3dmodel+xml"/>
</Types>
"""

    private const val RELATIONSHIPS = """<?xml version="1.0" encoding="UTF-8"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Target="/3D/3dmodel.model" Id="rel0" Type="http://schemas.microsoft.com/3dmanufacturing/2013/01/3dmodel"/>
</Relationships>
"""
}
