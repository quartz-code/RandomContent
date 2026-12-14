package com.metrolist.music.pulse.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Pulse: what is newer than the installed build, read from this repository's GitHub releases.
 * Only explicitly requested preview releases are offered alongside stable builds.
 * Plain Kotlin, so the phone and the computer read releases the same way.
 */
object PulseReleases {
    /** The repository is public, so no token: 60 requests an hour per address, a check is one. */
    const val API = "https://api.github.com/repos/quartz-code/RandomContent/releases?per_page=30"

    /** The phone's file in every release. */
    const val APK = "Pulse.apk"

    private const val NOTES_START = "<!-- notes -->"
    private const val NOTES_END = "<!-- /notes -->"

    data class Release(
        val build: Int,
        val page: String,
        /** Where to download [APK] from; null while CI is still uploading it. */
        val apk: String?,
        val apkSize: Long,
        val digest: String?,
        val files: Set<String>,
        val testBuild: Boolean,
        val date: String,
        val notes: List<String>,
        val assetApi: String? = null,
    )

    /** The newest release to offer, with what changed since the installed build. */
    data class Update(val release: Release, val notes: List<String>)

    @Serializable
    private data class GitHubRelease(
        @SerialName("tag_name") val tag: String = "",
        @SerialName("html_url") val page: String = "",
        val prerelease: Boolean = false,
        val draft: Boolean = false,
        @SerialName("published_at") val date: String? = null,
        val body: String? = null,
        val assets: List<GitHubAsset> = emptyList(),
    )

    @Serializable
    private data class GitHubAsset(
        val id: Long = 0,
        val name: String = "",
        @SerialName("browser_download_url") val url: String = "",
        val size: Long = 0,
        val digest: String? = null,
    )

    private val json = Json { ignoreUnknownKeys = true }

    /** Releases newest first; anything that is not a `build-N` (or is a draft) is left out. */
    fun parse(text: String): List<Release> =
        json.decodeFromString<List<GitHubRelease>>(text)
            .filter { !it.draft }
            .mapNotNull { release ->
                val build = release.tag.substringAfter("build-", "").toIntOrNull() ?: return@mapNotNull null
                if (release.tag != "build-$build" || build <= 0) return@mapNotNull null
                val root = "https://github.com/quartz-code/RandomContent/releases"
                if (release.page != "$root/tag/build-$build") return@mapNotNull null
                val files = release.assets.filter {
                    it.size > 0 && it.url == "$root/download/build-$build/${it.name}"
                }
                val apk = files.firstOrNull { it.name == APK && it.digest?.matches(Regex("sha256:[a-f0-9]{64}")) == true }
                Release(
                    build, release.page, apk?.url, apk?.size ?: 0, apk?.digest,
                    files.map { it.name }.toSet(), release.prerelease, release.date.orEmpty(),
                    notesOf(release.body.orEmpty()),
                    apk?.id?.takeIf { it > 0 }?.let { "https://api.github.com/repos/quartz-code/RandomContent/releases/assets/$it" },
                )
            }
            .sortedByDescending { it.build }

    /**
     * The newest release above [current] in the listener's channel, or null when there is none.
     * [needApk] skips a release whose phone file is not uploaded yet. The notes gather every
     * release skipped over, newest first, so a jump of several builds shows all that changed;
     * a build without its own notes repeats the last ones, which are then shown once.
     */
    fun update(releases: List<Release>, current: Int, testBuilds: Boolean, needApk: Boolean): Update? {
        if (current <= 0) return null
        val newer = releases.filter { it.build > current && (testBuilds || !it.testBuild) }
        val newest = newer.firstOrNull { !needApk || it.apk != null } ?: return null
        val notes = newer.filter { it.build <= newest.build }.flatMap { it.notes }.distinct()
        return Update(newest, notes)
    }

    /** The changelog lines CI puts between the markers in a release's description. */
    fun notesOf(body: String): List<String> {
        val start = body.indexOf(NOTES_START)
        val end = body.indexOf(NOTES_END)
        if (start < 0 || end < start) return emptyList()
        return body.substring(start + NOTES_START.length, end)
            .lines()
            .map { it.trim() }
            .filter { it.startsWith("- ") }
            .map { it.removePrefix("- ").trim() }
            .filter { line -> line.any { it in 'А'..'я' || it == 'ё' || it == 'Ё' } }
    }
}
