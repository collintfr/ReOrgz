package com.collintfr.reorgz.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class UpdatesTest {
    private fun answer(tag: String, asset: String = "https://github.com/a/b/reorgz.apk", extra: String = "") =
        """{"tag_name":"$tag"$extra,"body":"## [1.10.0](https://x.example) (2026-12-23)\n\n### Features\n\n* **sync:** show the server ([abcdef1](https://x.example/c))\n* see [the guide](https://x.example)\n","assets":[{"name":"notes.txt","browser_download_url":"https://github.com/a/b/notes.txt"},{"name":"reorgz.apk","browser_download_url":"$asset","size":9,"digest":"sha256:0a"}],"other":1}"""

    @Test
    fun `offers only a newer, finished release with an app`() {
        assertEquals(Update("1.10.0", "Features\n• sync: show the server\n• see the guide", "https://github.com/a/b/reorgz.apk", 9, "0a"), Updates.find(answer("v1.10.0"), "1.9.3"))
        for (now in listOf("1.10.0", "1.10.1", "2.0.0")) assertNull(Updates.find(answer("v1.10.0"), now), now)
        assertNull(Updates.find(answer("v2.0.0", extra = ",\"prerelease\":true"), "1.0.0"))
        assertNull(Updates.find(answer("v2.0.0", extra = ",\"draft\":true"), "1.0.0"))
        assertNull(Updates.find(answer("nightly"), "1.0.0"))
        assertNull(Updates.find(answer("v2.0.0", asset = "http://bad.example/reorgz.apk"), "1.0.0"))
    }

    @Test
    fun `versions compare by number`() = forAll(make = { List(6) { nextInt(0, 15) } }) { n ->
        val (a, b) = Version(n[0], n[1], n[2]) to Version(n[3], n[4], n[5])
        assertEquals(a, Version.parse("v$a"))
        assertEquals(n.take(3).fold(0) { x, y -> x * 100 + y } > n.drop(3).fold(0) { x, y -> x * 100 + y }, Updates.isNewer("$a", "$b"))
    }
}
