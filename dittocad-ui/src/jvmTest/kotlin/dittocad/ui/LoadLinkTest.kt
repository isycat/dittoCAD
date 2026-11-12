package dittocad.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A link to the web app with `#load=<url>` names the file to open, its address plain or URL-encoded. */
class LoadLinkTest {
    private val url = "https://storage.googleapis.com/dittocad-shared/nozzle-tin/nozzle-tin-box-case%20v10.step"

    @Test
    fun aPlainAddressIsFetchedAsWritten() {
        assertEquals(url, LoadLink.urlOf("#load=$url"))
        assertEquals(url, LoadLink.urlOf("load=$url"))
    }

    @Test
    fun anEncodedAddressIsDecoded() {
        val encoded = "https%3A%2F%2Fstorage.googleapis.com%2Fdittocad-shared%2Fnozzle-tin%2Fnozzle-tin-box-case%2520v10.step"
        assertEquals(url, LoadLink.urlOf("#load=$encoded"))
        assertEquals("HTTP://a.b/c d.step", LoadLink.urlOf("#load=HTTP%3A%2F%2Fa.b%2Fc%20d.step"))
    }

    @Test
    fun onlyWebAddressesAreLoaded() {
        assertNull(LoadLink.urlOf(""))
        assertNull(LoadLink.urlOf("#other=https://a.b/c.step"))
        assertNull(LoadLink.urlOf("#load=javascript:alert(1)"))
        assertNull(LoadLink.urlOf("#load=file:///c/x.step"))
        assertNull(LoadLink.urlOf("#load="))
    }

    @Test
    fun theFileIsNamedFromItsAddress() {
        assertEquals("nozzle-tin-box-case v10.step", LoadLink.fileNameOf(url))
        assertEquals("a.stp", LoadLink.fileNameOf("https://x.y/a.stp?alt=media#top"))
        assertEquals(FileForm.STEP, FileForm.of(LoadLink.fileNameOf(url)))
    }

    @Test
    fun escapesThatAreNotOneStayAsWritten() {
        assertEquals("100% é", LoadLink.decode("100% %C3%A9"))
        assertEquals("%-1%z", LoadLink.decode("%-1%z"))
    }
}
