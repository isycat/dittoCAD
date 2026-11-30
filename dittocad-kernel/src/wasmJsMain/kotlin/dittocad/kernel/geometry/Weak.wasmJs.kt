package dittocad.kernel.geometry

// The browser's own weak reference to [target], and what it still holds: null once nothing else holds that.
@JsFun("(target) => new WeakRef(target)")
private external fun weakRefTo(target: JsAny): JsAny

@JsFun("(reference) => reference.deref() ?? null")
private external fun heldBy(reference: JsAny): JsAny?

internal actual class Weak<T : Any> actual constructor(value: T) {
    private val reference = weakRefTo(value.toJsReference())

    actual fun get(): T? = heldBy(reference)?.unsafeCast<JsReference<T>>()?.get()
}
