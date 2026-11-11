package dittocad.exchange.worker

import dittocad.code.kotlin.KotlinScripts
import dittocad.model.exchange.ExchangeWork

/**
 * Answers each message the page posts, a STEP request as text, with its answer as text, one at a time; then says it is
 * ready. A message posted while the module still loads finds no one to answer it, so the page holds its requests until it
 * hears the worker is ready.
 */
@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("(handle) => { self.onmessage = (event) => self.postMessage(handle(event.data)); self.postMessage('ready'); }")
private external fun answerEach(handle: (String) -> String)

fun main() {
    val scripts = KotlinScripts()
    answerEach { request -> ExchangeWork.handle(request, scripts) }
}
