package dittocad.model.exchange

import dittocad.exchange.mesh.MeshSolid
import dittocad.exchange.mesh.SolidMesh
import dittocad.exchange.mesh.StlExport
import dittocad.exchange.mesh.ThreeMfExport
import dittocad.exchange.step.StepException
import dittocad.model.document.Document
import dittocad.model.evaluation.Evaluator
import kotlinx.serialization.Serializable

/** The mesh forms a document's volumes are written in for printing. */
@Serializable
enum class MeshForm { STL, THREE_MF }

/**
 * Documents as meshes for printing: every volume of every part, evaluated, meshed within [CHORD] millimetres of its exact
 * surfaces, and written as binary STL (one soup) or 3MF (an object per volume, named, in millimetres).
 */
object MeshDocuments {
    /** How close a printed mesh comes to the exact surfaces, in millimetres: finer than any printer's layer or nozzle. */
    const val CHORD = 0.01

    /** [document] titled [title] in [form], each part evaluated by [evaluator], stamped [timestamp]. */
    fun write(document: Document, title: String, evaluator: Evaluator, form: MeshForm, timestamp: String): ByteArray {
        val several = document.parts.size > 1
        val meshes = document.parts.flatMap { part ->
            evaluator.evaluate(document, part.id).bodies.entries.sortedBy { it.key }.map { (id, body) ->
                val name = StepDocuments.nameOf(part, id).let { if (several) "${part.name} $it" else it }
                SolidMesh.of(MeshSolid(name, body), CHORD)
            }
        }
        if (meshes.isEmpty()) throw StepException("$title has no volume to write")
        return when (form) {
            MeshForm.STL -> StlExport.write(title, meshes, CHORD)
            MeshForm.THREE_MF -> ThreeMfExport.write(title, meshes, CHORD, timestamp)
        }
    }
}
