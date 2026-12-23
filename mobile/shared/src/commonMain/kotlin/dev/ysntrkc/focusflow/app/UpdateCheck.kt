package dev.ysntrkc.focusflow.app

import dev.ysntrkc.focusflow.api.ApiJson
import dev.ysntrkc.focusflow.api.send
import io.ktor.client.HttpClient
import io.ktor.client.request.parameter
import io.ktor.client.request.url
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A newer APK on GitHub Releases. */
public data class AppUpdate(val version: String, val downloadUrl: String)

/** Remembers the version whose banner the user closed. */
public interface DismissedUpdateStore {
    public fun read(): String?

    public fun write(version: String)
}

/**
 * Looks for a newer `android-v*` release on GitHub (§3.13). The desktop app releases from the same
 * repository, so GitHub's own "latest release" can be the wrong app. A failed check stays silent.
 *
 * @param http a client without the account's tokens; the request goes to GitHub, not to our api.
 */
public class UpdateCheck(
    private val http: HttpClient,
    private val currentVersion: String,
    private val store: DismissedUpdateStore,
    private val nowMs: () -> Long,
) {
    private var checking = false
    private var checkedAt: Long? = null
    private val dismissed = MutableStateFlow(store.read())

    private val _available = MutableStateFlow<AppUpdate?>(null)

    /** The newest release above the installed version, also after its banner was closed. */
    public val available: StateFlow<AppUpdate?> = _available.asStateFlow()

    /** The version whose banner stays closed. */
    public val dismissedVersion: StateFlow<String?> = dismissed.asStateFlow()

    /** Called whenever the app comes to the foreground, on one thread; asks GitHub every six hours at most. */
    public suspend fun check() {
        val last = checkedAt
        if (checking || (last != null && nowMs() - last in 0 until INTERVAL_MS)) return
        checking = true
        try {
            val response = http.send {
                url(RELEASES_URL)
                parameter("per_page", 100)
            }
            if (response.status.value != 200) return
            _available.value = newest(ApiJson.decodeFromString(response.bodyAsText()))
            checkedAt = nowMs()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Offline, or an answer this version cannot read: the next foreground asks again.
        } finally {
            checking = false
        }
    }

    /** Closes the banner until a newer version comes out. */
    public fun dismiss() {
        val version = _available.value?.version ?: return
        store.write(version)
        dismissed.value = version
    }

    private fun newest(releases: List<Release>): AppUpdate? {
        val installed = Version.parse(currentVersion) ?: return null
        return releases.filter { !it.draft && !it.prerelease }
            .mapNotNull { release ->
                val version = release.tag.takeIf { it.startsWith(TAG_PREFIX) }?.let { Version.parse(it.removePrefix(TAG_PREFIX)) }
                val apk = release.assets.find { it.name.endsWith(".apk") && it.url.startsWith(DOWNLOAD_PREFIX) }
                if (version == null || apk == null || version <= installed) null else version to apk.url
            }
            .maxByOrNull { it.first }
            ?.let { (version, url) -> AppUpdate(version.toString(), url) }
    }

    @Serializable
    private data class Release(
        @SerialName("tag_name") val tag: String,
        val draft: Boolean = false,
        val prerelease: Boolean = false,
        val assets: List<Asset> = emptyList(),
    )

    @Serializable
    private data class Asset(val name: String, @SerialName("browser_download_url") val url: String)

    private data class Version(val major: Int, val minor: Int, val patch: Int) : Comparable<Version> {
        override fun compareTo(other: Version) = compareValuesBy(this, other, Version::major, Version::minor, Version::patch)

        override fun toString() = "$major.$minor.$patch"

        companion object {
            private val PATTERN = Regex("(\\d{1,4})\\.(\\d{1,4})\\.(\\d{1,4})")

            fun parse(text: String): Version? =
                PATTERN.matchEntire(text)?.destructured?.let { (major, minor, patch) -> Version(major.toInt(), minor.toInt(), patch.toInt()) }
        }
    }

    private companion object {
        const val TAG_PREFIX = "android-v"
        const val RELEASES_URL = "https://api.github.com/repos/ysntrkc/focusflow/releases"
        const val DOWNLOAD_PREFIX = "https://github.com/ysntrkc/focusflow/releases/download/"
        const val INTERVAL_MS = 6 * 60 * 60 * 1000L
    }
}
