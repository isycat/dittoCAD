@file:OptIn(ExperimentalWasmJsInterop::class)

package dittocad.github

import kotlinx.coroutines.await
import kotlinx.serialization.json.Json
import kotlin.io.encoding.Base64
import kotlin.js.Promise

/** The working copy of the repository [name] in the browser's own database for this domain, and the files read of it, under its name. */
class KeptInBrowser(private val name: String) : KeptCopy {
    override suspend fun copy(): WorkingCopy? = kept(COPIES, name)?.let { Json.decodeFromString(it) }

    override suspend fun keep(copy: WorkingCopy) = keep(COPIES, name, Json.encodeToString(copy))

    override suspend fun content(blob: String): ByteArray? = kept(CONTENTS, "$name/$blob")?.let(Base64::decode)

    // As base64, the one way bytes cross to the browser at once and not one by one.
    override suspend fun keep(blob: String, content: ByteArray) = keep(CONTENTS, "$name/$blob", Base64.encode(content))

    override suspend fun drop(blobs: Set<String>) = blobs.forEach { drop(database().await(), CONTENTS, "$name/$it").await<JsAny?>() }

    override suspend fun forget() {
        forget(database().await(), name).await<JsAny?>()
    }

    private companion object {
        const val COPIES = "copies"
        const val CONTENTS = "contents"
    }
}

// The database is opened once for the page, and holds each kind in a store of its own.
@JsFun(
    """(() => {
        let opened;
        const open = () => opened ??= new Promise((done, failed) => {
            const asked = indexedDB.open('dittocad-github', 1);
            asked.onupgradeneeded = () => ['copies', 'contents'].forEach((store) => asked.result.createObjectStore(store));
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
    """(db, store, key) => new Promise((done, failed) => {
        const work = db.transaction(store, 'readwrite');
        work.objectStore(store).delete(key);
        work.oncomplete = () => done(null);
        work.onabort = () => failed(work.error);
    })""",
)
private external fun drop(db: JsAny, store: String, key: String): Promise<JsAny?>

@JsFun(
    """(db, name) => new Promise((done, failed) => {
        const work = db.transaction(['copies', 'contents'], 'readwrite', { durability: 'strict' });
        work.objectStore('copies').delete(name);
        work.objectStore('contents').delete(IDBKeyRange.bound(name + '/', name + '0', false, true));
        work.oncomplete = () => done(null);
        work.onabort = () => failed(work.error);
    })""",
)
private external fun forget(db: JsAny, name: String): Promise<JsAny?>
