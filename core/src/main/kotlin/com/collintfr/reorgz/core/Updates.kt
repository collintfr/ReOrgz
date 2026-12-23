package com.collintfr.reorgz.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

data class Version(val major: Int, val minor: Int, val patch: Int) : Comparable<Version> {
    override fun compareTo(other: Version): Int = compareValuesBy(this, other, { it.major }, { it.minor }, { it.patch })
    override fun toString() = "$major.$minor.$patch"

    companion object {
        private val FORMAT = Regex("""v?(\d{1,4})\.(\d{1,3})\.(\d{1,3})""")
        fun parse(text: String): Version? = FORMAT.matchEntire(text.trim())?.destructured?.let { (a, b, c) -> Version(a.toInt(), b.toInt(), c.toInt()) }
    }
}

/** A newer app. [sha256] is empty if GitHub doesn't give it. */
@Serializable
data class Update(val version: String, val notes: String, val url: String, val size: Long, val sha256: String)

object Updates {
    @Serializable
    private data class Release(
        @SerialName("tag_name") val tag: String = "", val body: String? = null, val draft: Boolean = false, val prerelease: Boolean = false, val assets: List<Asset> = emptyList(),
    )

    @Serializable
    private data class Asset(val name: String = "", @SerialName("browser_download_url") val url: String = "", val size: Long = 0, val digest: String? = null)

    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    /** Reads GitHub's answer about the latest release. Returns null if it has no newer app. */
    fun find(answer: String, current: String): Update? {
        val r = json.decodeFromString(Release.serializer(), answer)
        val version = Version.parse(r.tag) ?: return null
        val asset = r.assets.firstOrNull { it.name.endsWith(".apk") && it.url.startsWith("https://github.com/") } ?: return null
        if (r.draft || r.prerelease || !isNewer(version.toString(), current)) return null
        return Update(version.toString(), plain(r.body.orEmpty()), asset.url, asset.size, asset.digest.orEmpty().substringAfter("sha256:", ""))
    }

    fun isNewer(version: String, current: String): Boolean {
        val new = Version.parse(version) ?: return false
        return new > (Version.parse(current) ?: return true)
    }

    /** Turns the Markdown of the release notes into plain text. */
    private fun plain(markdown: String): String = markdown.lines()
        .filterNot { it.startsWith("# ") || it.startsWith("## ") }
        .joinToString("\n") { line ->
            line.replace(Regex("""\s*\(\[[0-9a-f]{7,}]\([^)]*\)\)"""), "").replace(Regex("""\[([^\]]*)]\([^)]*\)"""), "$1")
                .replace("**", "").replace(Regex("^#+ "), "").replace(Regex("^[*-] "), "• ")
        }.replace(Regex("\n{2,}"), "\n").trim()
}
