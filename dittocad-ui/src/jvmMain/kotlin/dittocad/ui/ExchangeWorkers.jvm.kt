package dittocad.ui

import dittocad.code.kotlin.KotlinScripts
import dittocad.model.document.Document
import dittocad.model.document.PartId
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.F3dDocuments
import dittocad.model.exchange.MeshDocuments
import dittocad.model.exchange.MeshFile
import dittocad.model.exchange.MeshForm
import dittocad.model.exchange.MeshSettings
import dittocad.model.exchange.OpenedStep
import dittocad.model.exchange.StepDocuments
import dittocad.model.exchange.WrittenStep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal actual suspend fun writeStep(document: Document, title: String, timestamp: String, embed: Boolean): WrittenStep =
    withContext(Dispatchers.Default) { StepDocuments.written(document, title, Evaluator(scripts = KotlinScripts()), timestamp, embed) }

internal actual suspend fun readF3d(bytes: ByteArray, file: String): OpenedStep =
    withContext(Dispatchers.Default) { F3dDocuments.read(bytes, file) }

internal actual suspend fun readStep(text: String, file: String, asDocument: Boolean): OpenedStep =
    withContext(Dispatchers.Default) { StepDocuments.read(text, file, asDocument, ParallelTasks) }

internal actual suspend fun writeMesh(document: Document, title: String, timestamp: String, wanted: MeshWanted): List<MeshFile> =
    withContext(Dispatchers.Default) {
        // Evaluated afresh only where the window has no evaluation of a part standing for the document as it is.
        val fresh by lazy { Evaluator(scripts = KotlinScripts()) }
        val evaluationOf = { part: PartId -> wanted.evaluated?.invoke(part) ?: fresh.evaluate(document, part) }
        val (files, meshes) = MeshDocuments.write(
            document,
            title,
            evaluationOf,
            wanted.form,
            timestamp,
            wanted.settings,
            wanted.parts,
            wanted.kept,
            ParallelTasks,
        )
        wanted.meshes = meshes
        files
    }
