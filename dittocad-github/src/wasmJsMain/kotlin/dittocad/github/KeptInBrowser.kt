@file:OptIn(ExperimentalWasmJsInterop::class)

package dittocad.github

import kotlinx.coroutines.await
import kotlinx.serialization.json.Json
import kotlin.js.Promise

/** The working copy of the repository [name] in the browser's own database for this domain, and the files read of every repository. */
class KeptInBrowser(private val name: String) : KeptCopy {
    override suspend fun copy(): WorkingCopy? = kept(COPIES, name).await<JsString?>()?.toString()?.let { Json.decodeFromString(it) }

    override suspend fun keep(copy: WorkingCopy) {
        keep(COPIES, name, Json.encodeToString(copy)).await<JsAny?>()
    }

    override suspend fun text(blob: String): String? = kept(TEXTS, blob).await<JsString?>()?.toString()

    override suspend fun keep(blob: String, text: String) {
        keep(TEXTS, blob, text).await<JsAny?>()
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
        return (store, key) => open().then((db) => new Promise((done, failed) => {
            const asked = db.transaction(store).objectStore(store).get(key);
            asked.onsuccess = () => done(asked.result ?? null);
            asked.onerror = () => failed(asked.error);
        }));
    })()""",
)
private external fun kept(store: String, key: String): Promise<JsString?>

@JsFun(
    """(() => {
        let opened;
        const open = () => opened ??= new Promise((done, failed) => {
            const asked = indexedDB.open('dittocad-github', 1);
            asked.onupgradeneeded = () => ['copies', 'texts'].forEach((store) => asked.result.createObjectStore(store));
            asked.onsuccess = () => done(asked.result);
            asked.onerror = () => { opened = undefined; failed(asked.error); };
        });
        return (store, key, text) => open().then((db) => new Promise((done, failed) => {
            const work = db.transaction(store, 'readwrite', { durability: 'strict' });
            work.objectStore(store).put(text, key);
            work.oncomplete = () => done(null);
            work.onabort = () => failed(work.error);
        }));
    })()""",
)
private external fun keep(store: String, key: String, text: String): Promise<JsAny?>
