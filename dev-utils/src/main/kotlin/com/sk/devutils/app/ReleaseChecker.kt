package com.sk.devutils.app

import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import tools.jackson.core.JacksonException
import tools.jackson.databind.json.JsonMapper

internal data class ReleaseCheck(val current: String, val latest: String, val updateAvailable: Boolean, val releaseUrl: String)

internal class ReleaseChecker(
    private val current: String,
    private val fetch: () -> String = { fetchLatest() }
) {
    fun check(): ReleaseCheck {
        val currentVersion = ReleaseVersion.parse(current)
        val root = try {
            JsonMapper.builder().build().readTree(fetch())
        } catch (failure: JacksonException) {
            throw IOException("The release response is not valid JSON", failure)
        }
        val tagNode = root?.get("tag_name")
        if (tagNode == null || !tagNode.isString) throw IOException("The release tag is missing")
        val tag = tagNode.stringValue()
        if (!tag.startsWith(TAG_PREFIX)) throw IOException("The latest release is not a Dev Utils release")
        val version = tag.removePrefix(TAG_PREFIX)
        val latestVersion = try {
            ReleaseVersion.parse(version)
        } catch (failure: IllegalArgumentException) {
            throw IOException("The release tag contains an invalid version", failure)
        }
        return ReleaseCheck(current, version, latestVersion > currentVersion, RELEASE_PAGE + tag)
    }

    companion object {
        private const val TAG_PREFIX = "dev-utils-v"
        private const val RELEASE_PAGE = "https://github.com/siddhivinayak-sk/dev-utils/releases/tag/"
        private val API = URI.create("https://api.github.com/repos/siddhivinayak-sk/dev-utils/releases/latest")
        private const val MAX_BYTES = 1_048_576L

        internal fun fetchLatest(uri: URI = API): String {
            val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER).build()
            val request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10))
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "Dev-Utils-Update-Check")
                .GET().build()
            val response = client.send(
                request,
                HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofString(), MAX_BYTES)
            )
            if (response.statusCode() != 200) throw IOException("Release server returned HTTP ${response.statusCode()}")
            return response.body()
        }
    }
}
