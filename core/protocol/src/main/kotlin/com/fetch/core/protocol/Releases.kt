package com.fetch.core.protocol

import com.fetch.core.model.Release
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Reads GitHub's answer about the latest release. */
object Releases {
    const val FEED = "https://api.github.com/repos/OpiKula2877/Fetch/releases/latest"
    /** Files from anywhere else are not ours, whatever the answer says. */
    const val HOME = "https://github.com/OpiKula2877/Fetch/releases/download/"
    const val SETUP = "-setup.exe"
    const val PROOF = ".sig"
    const val MAX_SIZE = 400L * 1024 * 1024

    /** How long the last answer is good enough: when somebody opens the app, and while nobody looks. */
    const val WHEN_OPENED = 15 * 60_000L
    const val IN_BACKGROUND = 6 * 3_600_000L

    /** Whether to ask again. A last look in the future means the clock was moved, so it counts for nothing. */
    fun due(last: Long, now: Long, atLeast: Long): Boolean = now - last !in 0 until atLeast

    @Serializable private data class Answer(@SerialName("tag_name") val tag: String = "", val draft: Boolean = false, val prerelease: Boolean = false, val body: String? = null, val assets: List<Asset> = emptyList())
    @Serializable private data class Asset(val name: String = "", val size: Long = 0, val digest: String? = null, @SerialName("browser_download_url") val url: String = "")

    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    /**
     * The release in [text] when it is newer than [installed] and can be checked, otherwise null.
     * Throws when the answer isn't one, so the caller can tell "up to date" from "couldn't ask".
     */
    fun newer(text: String, installed: String, home: String = HOME): Release? = find(text, installed, home, ".apk")

    /** The same for the installer for Windows. Next to it lies its signature; without one it is as good as not there. */
    fun newerForWindows(text: String, installed: String, home: String = HOME): Release? = find(text, installed, home, SETUP)?.let { r ->
        val proof = r.url + PROOF
        r.takeIf { json.decodeFromString<Answer>(text).assets.any { it.url == proof } }?.copy(proof = proof)
    }

    /** What is signed for an installer: its hash alone would let an old one pass for a new version. */
    fun signed(version: String, sha256: String) = "fetch-windows-v1|$version|$sha256".toByteArray()

    private fun find(text: String, installed: String, home: String, end: String): Release? {
        val a = json.decodeFromString<Answer>(text)
        require(a.tag.isNotBlank()) { "no release in the answer" }
        if (a.draft || a.prerelease || !Versions.newer(a.tag, installed)) return null
        val file = a.assets.firstOrNull { it.name.endsWith(end, ignoreCase = true) && it.url.startsWith(home) && it.size in 1..MAX_SIZE } ?: return null
        val sum = file.digest?.removePrefix("sha256:")?.lowercase()?.takeIf { d -> d.length == 64 && d.all { it in '0'..'9' || it in 'a'..'f' } } ?: return null
        return Release(a.tag.trim().removePrefix("v").removePrefix("V"), file.url, file.size, sum, summary(a.body.orEmpty()))
    }

    /** The first few points of the release notes, without their markup. */
    private fun summary(body: String): String =
        body.lines().map { it.trim() }.filter { it.startsWith("- ") || it.startsWith("* ") }.take(4)
            .joinToString("\n") { "• " + it.drop(2).replace("**", "").replace("`", "").take(140) }
}
