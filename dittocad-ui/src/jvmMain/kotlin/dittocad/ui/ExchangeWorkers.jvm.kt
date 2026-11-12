package dittocad.ui

import dittocad.code.kotlin.KotlinScripts
import dittocad.model.document.Document
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.MeshDocuments
import dittocad.model.exchange.MeshForm
import dittocad.model.exchange.OpenedStep
import dittocad.model.exchange.StepDocuments
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal actual suspend fun writeStep(document: Document, title: String, timestamp: String, embed: Boolean): String =
    withContext(Dispatchers.Default) { StepDocuments.write(document, title, Evaluator(scripts = KotlinScripts()), timestamp, embed) }

internal actual suspend fun readStep(text: String, file: String, asDocument: Boolean): OpenedStep =
    withContext(Dispatchers.Default) { StepDocuments.read(text, file, asDocument, ParallelTasks) }

internal actual suspend fun writeMesh(document: Document, title: String, form: MeshForm, timestamp: String): ByteArray =
    withContext(Dispatchers.Default) { MeshDocuments.write(document, title, Evaluator(scripts = KotlinScripts()), form, timestamp) }
