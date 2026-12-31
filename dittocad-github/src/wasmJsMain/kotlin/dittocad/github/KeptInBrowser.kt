@file:OptIn(ExperimentalWasmJsInterop::class)

package dittocad.github

import kotlinx.coroutines.await
import kotlinx.serialization.json.Json
import kotlin.js.Promise

/** The working copy of the repository [name] in the browser's own database for this domain, and the files read of it, under its name. */
class KeptInBrowser(private val name: String) : KeptCopy {
    override suspend fun copy(): WorkingCopy? = kept(COPIES, name)?.let { Json.decodeFromString(it) }

    override suspend fun keep(copy: WorkingCopy) = keep(COPIES, name, Json.encodeToString(copy))

    override suspend fun text(blob: String): String? = kept(TEXTS, "$name/$blob")

    override suspend fun keep(blob: String, text: String) = keep(TEXTS, "$name/$blob", text)

    override suspend fun forget() {
        forget(database().await(), name).await<JsAny?>()
    }

    private companion object {
        const val COPIES = "copies"
        const val TEXTS = "texts"
    }
}

// The database is opened once for the page, and holds each kind in a store of its own.
@JsFun(
    """(() => {
        let opened;
        const open = () => opened ??= new Promise((done, failed) => {
            const asked = indexedDB.open('dittocad-github', 1);
            asked.onupgradeneeded = () => ['copies', 'texts'].forEach((store) => asked.result.createObjectStore(store));
            asked.onsuccess = () => done(asked.result);
            asked.onerror = () => { opened = undefined; failed(asked.error); };
        });
        return () => open();
    })()""",
)
private external fun database(): Promise<JsAny>

private suspend fun kept(store: String, key: String): String? = read(database().await(), store, key).await<JsString?>()?.toString()

private suspend fun keep(store: String, key: String, text: String) {
    write(database().await(), store, key, text).await<JsAny?>()
}

@JsFun(
    """(db, store, key) => new Promise((done, failed) => {
        const asked = db.transaction(store).objectStore(store).get(key);
        asked.onsuccess = () => done(asked.result ?? null);
        asked.onerror = () => failed(asked.error);
    })""",
)
private external fun read(db: JsAny, store: String, key: String): Promise<JsString?>

@JsFun(
    """(db, store, key, text) => new Promise((done, failed) => {
        const work = db.transaction(store, 'readwrite', { durability: 'strict' });
        work.objectStore(store).put(text, key);
        work.oncomplete = () => done(null);
        work.onabort = () => failed(work.error);
    })""",
)
private external fun write(db: JsAny, store: String, key: String, text: String): Promise<JsAny?>

@JsFun(
    """(db, name) => new Promise((done, failed) => {
        const work = db.transaction(['copies', 'texts'], 'readwrite', { durability: 'strict' });
        work.objectStore('copies').delete(name);
        work.objectStore('texts').delete(IDBKeyRange.bound(name + '/', name + '0', false, true));
        work.oncomplete = () => done(null);
        work.onabort = () => failed(work.error);
    })""",
)
private external fun forget(db: JsAny, name: String): Promise<JsAny?>
