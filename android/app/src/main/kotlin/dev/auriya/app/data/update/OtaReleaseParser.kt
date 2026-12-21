package dev.auriya.app.data.update

import java.io.InputStream
import java.net.URI
import java.security.MessageDigest
import java.util.Locale

private const val DEFAULT_RELEASES_URL = "https://github.com/pavelc4/auriya/releases/latest"

data class SemVer(
    val major: Int,
    val minor: Int,
    val patch: Int,
) : Comparable<SemVer> {
    override fun compareTo(other: SemVer): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        return patch.compareTo(other.patch)
    }

    override fun toString(): String = "$major.$minor.$patch"

    companion object {
        private val SEMVER_REGEX = Regex("""(\d+)\.(\d+)(?:\.(\d+))?""")

        fun parse(raw: String): SemVer? {
            val match = SEMVER_REGEX.find(raw.trim()) ?: return null
            val major = match.groupValues[1].toIntOrNull() ?: return null
            val minor = match.groupValues[2].toIntOrNull() ?: return null
            val patch = match.groupValues.getOrNull(3)?.takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 0
            return SemVer(major = major, minor = minor, patch = patch)
        }
    }
}

data class ReleaseAsset(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val localPath: String? = null,
    val sha256: String? = null,
)

data class ReleaseUpdate(
    val tagName: String,
    val version: String,
    val versionCode: Int?,
    val title: String,
    val changelog: String,
    val htmlUrl: String,
    val publishedAt: String,
    val moduleZip: ReleaseAsset?,
    val sha256Asset: ReleaseAsset?,
    val managerApk: ReleaseAsset?,
    val changelogAsset: ReleaseAsset? = null,
)

sealed interface OtaTarget {
    data class ModuleZip(
        val zip: ReleaseAsset,
        val sha256: ReleaseAsset?,
    ) : OtaTarget

    data class ManagerApk(
        val apk: ReleaseAsset,
    ) : OtaTarget

    data class BrowserRelease(
        val url: String,
    ) : OtaTarget
}

fun resolvePrimaryTarget(
    release: ReleaseUpdate,
    hasRoot: Boolean,
): OtaTarget =
    when {
        hasRoot && release.moduleZip != null -> OtaTarget.ModuleZip(release.moduleZip, release.sha256Asset)
        release.managerApk != null -> OtaTarget.ManagerApk(release.managerApk)
        else -> OtaTarget.BrowserRelease(release.htmlUrl)
    }

fun parseGithubReleaseJson(json: String): ReleaseUpdate? {
    val root = JsonParser.parse(json) as? JsonValue.Obj ?: return null
    val tagName = root.string("tag_name")?.trim().orEmpty()
    val cleanVersion = tagName.removePrefix("v").removePrefix("V")
    if (cleanVersion.isEmpty() || SemVer.parse(cleanVersion) == null) return null

    val title = root.string("name")?.trim()?.takeIf { it.isNotEmpty() } ?: "Auriya $tagName"
    val body = root.string("body")?.trim().orEmpty()
    val htmlUrl =
        root.string("html_url")?.trim()?.takeIf { isSafeGithubUrl(it) }
            ?: DEFAULT_RELEASES_URL
    val publishedAt = root.string("published_at")?.trim().orEmpty()

    val rawAssets =
        root.array("assets")?.items.orEmpty().mapNotNull { item ->
            val obj = item as? JsonValue.Obj ?: return@mapNotNull null
            val name = obj.string("name")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val url = obj.string("browser_download_url")?.trim()?.takeIf { isSafeGithubUrl(it) } ?: return@mapNotNull null
            val size = obj.long("size") ?: 0L
            ReleaseAsset(name = name, downloadUrl = url, sizeBytes = size)
        }

    val moduleZip =
        rawAssets.firstOrNull { it.name.endsWith("-release.zip", ignoreCase = true) }
            ?: rawAssets.firstOrNull { it.name.endsWith(".zip", ignoreCase = true) }

    return ReleaseUpdate(
        tagName = tagName,
        version = cleanVersion,
        versionCode = null,
        title = title,
        changelog = body,
        htmlUrl = htmlUrl,
        publishedAt = publishedAt,
        moduleZip = moduleZip,
        sha256Asset = findSha256Asset(rawAssets, moduleZip?.name),
        managerApk =
            rawAssets.firstOrNull { it.name.equals("auriya-app.apk", ignoreCase = true) }
                ?: rawAssets.firstOrNull { it.name.endsWith(".apk", ignoreCase = true) },
        changelogAsset =
            rawAssets.firstOrNull { it.name.equals("RELEASE.md", ignoreCase = true) }
                ?: rawAssets.firstOrNull { it.name.equals("CHANGELOG.md", ignoreCase = true) }
                ?: rawAssets.firstOrNull { it.name.endsWith(".md", ignoreCase = true) },
    )
}

private fun findSha256Asset(
    assets: List<ReleaseAsset>,
    zipName: String?,
): ReleaseAsset? {
    if (zipName != null) {
        assets.firstOrNull { it.name.equals("$zipName.sha256", ignoreCase = true) }?.let { return it }
    }
    return assets.firstOrNull { it.name.endsWith(".zip.sha256", ignoreCase = true) }
        ?: assets.firstOrNull { it.name.endsWith(".sha256", ignoreCase = true) }
}

fun parseFallbackUpdateJson(json: String): ReleaseUpdate? {
    val root = JsonParser.parse(json) as? JsonValue.Obj ?: return null
    val rawVersion = root.string("version")?.trim()?.removePrefix("v")?.removePrefix("V").orEmpty()
    if (rawVersion.isEmpty() || SemVer.parse(rawVersion) == null) return null

    val versionCode = root.long("versionCode")?.toInt()
    val zipUrl = root.string("zipUrl")?.trim()?.takeIf { isSafeGithubUrl(it) } ?: return null
    val changelogUrl =
        root.string("changelog")?.trim()?.takeIf { isSafeGithubUrl(it) }
            ?: DEFAULT_RELEASES_URL
    val zipName = zipUrl.substringAfterLast('/').ifEmpty { "auriya-$rawVersion-release.zip" }

    return ReleaseUpdate(
        tagName = "v$rawVersion",
        version = rawVersion,
        versionCode = versionCode,
        title = "Auriya v$rawVersion",
        changelog = "",
        htmlUrl = changelogUrl,
        publishedAt = "",
        moduleZip = ReleaseAsset(name = zipName, downloadUrl = zipUrl, sizeBytes = 0L),
        sha256Asset = ReleaseAsset(name = "$zipName.sha256", downloadUrl = "$zipUrl.sha256", sizeBytes = 0L),
        managerApk = null,
    )
}

fun isUpdateAvailable(
    installedVersion: String,
    installedModuleVersionCode: Int?,
    remote: ReleaseUpdate,
): Boolean {
    val localSemVer = SemVer.parse(installedVersion) ?: return false
    val remoteSemVer = SemVer.parse(remote.version) ?: return false
    val semVerCmp = remoteSemVer.compareTo(localSemVer)
    if (semVerCmp != 0) return semVerCmp > 0

    // Gradle encodes semver as MAJOR*10000+MINOR*100+PATCH (>= 10000), while module.prop uses git commit count.
    val remoteCode = remote.versionCode ?: return false
    val localCode = installedModuleVersionCode ?: return false
    return localCode < 10_000 && remoteCode > localCode
}

fun parseExpectedSha256(
    sha256FileContent: String,
    expectedFileName: String? = null,
): String? {
    val lineRegex = Regex("""^\s*([a-fA-F0-9]{64})(?:\s+\*?(.+?))?\s*$""")
    var firstHash: String? = null
    for (line in sha256FileContent.lineSequence()) {
        val match = lineRegex.matchEntire(line) ?: continue
        val hash = match.groupValues[1].lowercase(Locale.US)
        if (firstHash == null) firstHash = hash
        if (!expectedFileName.isNullOrBlank()) {
            val fileName = match.groupValues[2].trim().substringAfterLast('/')
            if (fileName == expectedFileName) return hash
        }
    }
    return firstHash
}

fun computeSha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()

fun computeSha256Hex(input: InputStream): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(16 * 1024)
    while (true) {
        val read = input.read(buffer)
        if (read <= 0) break
        digest.update(buffer, 0, read)
    }
    return digest.digest().toHexString()
}

/** Strips build suffixes such as `-debug` so headers show the release version only. */
fun cleanDisplayVersion(raw: String): String =
    SemVer.parse(raw)?.toString()
        ?: raw
            .trim()
            .trimStart('v', 'V')
            .substringBefore('-')
            .ifEmpty { "0.0.0" }

fun isMarkdownReleaseUrl(url: String): Boolean {
    if (!isSafeGithubUrl(url)) return false
    val path = runCatching { URI(url).path }.getOrNull() ?: return false
    return path.endsWith(".md", ignoreCase = true)
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return ""
    val kb = bytes / 1024.0
    if (kb < 1024.0) {
        return String.format(Locale.US, "%.0f KB", kb.coerceAtLeast(1.0))
    }
    return String.format(Locale.US, "%.1f MB", kb / 1024.0)
}

fun parseNightlyOtaJson(
    json: String,
    baseUrl: String,
): ReleaseUpdate? {
    val cleanBase = baseUrl.trim().trimEnd('/')
    if (cleanBase.isEmpty() || !isSafeOtaUrl(cleanBase, cleanBase)) return null

    val envelope = JsonParser.parse(json) as? JsonValue.Obj ?: return null
    val data = envelope.obj("data") ?: return null
    val buildId = data.string("id")?.trim().orEmpty()
    val rawVersion = data.string("version")?.trim()?.removePrefix("v")?.removePrefix("V").orEmpty()
    if (buildId.isEmpty() || rawVersion.isEmpty() || SemVer.parse(rawVersion) == null) return null

    val versionCode = data.long("versionCode")?.toInt() ?: return null
    val publishedAt = data.string("publishedAt")?.trim().orEmpty()
    val commit = data.obj("commit")
    val commitSha = commit?.string("sha")?.trim().orEmpty()
    val commitMessage = commit?.string("message")?.trim().orEmpty()
    val commitUrl =
        commit?.string("url")?.trim()?.takeIf { isSafeOtaUrl(it, cleanBase) }
            ?: DEFAULT_RELEASES_URL

    val parsedAssets =
        data.array("assets")?.items.orEmpty().mapNotNull { item ->
            val obj = item as? JsonValue.Obj ?: return@mapNotNull null
            val id = obj.string("id")?.trim().orEmpty()
            val fileName = obj.string("fileName")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val rawUrl = obj.string("url")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val resolvedUrl = if (rawUrl.startsWith("/")) "$cleanBase$rawUrl" else rawUrl
            if (!isSafeOtaUrl(resolvedUrl, cleanBase)) return@mapNotNull null
            val size = obj.long("size") ?: 0L
            val sha256 =
                obj.string("sha256")?.trim()?.lowercase(Locale.US)?.takeIf { it.length == 64 }
            id to ReleaseAsset(name = fileName, downloadUrl = resolvedUrl, sizeBytes = size, sha256 = sha256)
        }.toMap()

    val moduleZip = parsedAssets["module"] ?: return null
    val managerApk = parsedAssets["apk"]
    val changelog =
        buildString {
            if (commitSha.isNotEmpty()) append("Commit: ").append(commitSha.take(7))
            if (commitMessage.isNotEmpty()) {
                if (isNotEmpty()) append('\n')
                append(commitMessage)
            }
        }

    return ReleaseUpdate(
        tagName = "nightly-$buildId",
        version = rawVersion,
        versionCode = versionCode,
        title = "Auriya Nightly $rawVersion ($versionCode)",
        changelog = changelog,
        htmlUrl = commitUrl,
        publishedAt = publishedAt,
        moduleZip = moduleZip,
        sha256Asset = moduleZip.sha256?.let { ReleaseAsset(name = "${moduleZip.name}.sha256", downloadUrl = moduleZip.downloadUrl, sizeBytes = 64L, sha256 = it) },
        managerApk = managerApk,
    )
}

fun isSafeOtaUrl(
    url: String,
    otaBaseUrl: String? = null,
): Boolean {
    if (isSafeGithubUrl(url)) return true
    val cleanBase = otaBaseUrl?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() } ?: return false
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    val baseUri = runCatching { URI(cleanBase) }.getOrNull() ?: return false
    return uri.scheme.equals("https", ignoreCase = true) &&
        baseUri.scheme.equals("https", ignoreCase = true) &&
        !uri.host.isNullOrBlank() &&
        uri.host.equals(baseUri.host, ignoreCase = true) &&
        (uri.port == baseUri.port)
}

fun isSafeGithubUrl(url: String): Boolean {
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    val host = uri.host?.lowercase(Locale.US) ?: return false
    val path = uri.path ?: ""
    return when (host) {
        "github.com" -> path.startsWith("/pavelc4/auriya", ignoreCase = true)
        "raw.githubusercontent.com" -> path.startsWith("/pavelc4/auriya/", ignoreCase = true)
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "github-releases.githubusercontent.com",
        -> true
        else -> false
    }
}

private fun ByteArray.toHexString(): String =
    joinToString(separator = "") { b -> "%02x".format(Locale.US, b) }

// Minimal RFC 8259 JSON parser so unit tests run on pure JVM without Android org.json stubs.
private sealed interface JsonValue {
    data class Obj(val fields: Map<String, JsonValue>) : JsonValue {
        fun string(key: String): String? = (fields[key] as? Str)?.value

        fun long(key: String): Long? = (fields[key] as? Num)?.value?.toLong()

        fun obj(key: String): Obj? = fields[key] as? Obj

        fun array(key: String): Arr? = fields[key] as? Arr
    }

    data class Arr(val items: List<JsonValue>) : JsonValue

    data class Str(val value: String) : JsonValue

    data class Num(val value: Double) : JsonValue

    data class Bool(val value: Boolean) : JsonValue

    data object Null : JsonValue
}

private class JsonParser private constructor(
    private val input: String,
) {
    private var index = 0

    companion object {
        fun parse(raw: String): JsonValue? =
            runCatching {
                val parser = JsonParser(raw)
                val value = parser.readValue()
                parser.skipWhitespace()
                if (parser.index == parser.input.length) value else null
            }.getOrNull()
    }

    private fun readValue(): JsonValue {
        skipWhitespace()
        if (index >= input.length) error("Unexpected end of JSON")
        return when (val ch = input[index]) {
            '{' -> readObject()
            '[' -> readArray()
            '"' -> JsonValue.Str(readString())
            't' -> {
                expectLiteral("true")
                JsonValue.Bool(true)
            }
            'f' -> {
                expectLiteral("false")
                JsonValue.Bool(false)
            }
            'n' -> {
                expectLiteral("null")
                JsonValue.Null
            }
            '-', in '0'..'9' -> readNumber()
            else -> error("Unexpected character $ch at $index")
        }
    }

    private fun readObject(): JsonValue.Obj {
        index++
        skipWhitespace()
        val fields = linkedMapOf<String, JsonValue>()
        if (peek() == '}') {
            index++
            return JsonValue.Obj(fields)
        }
        while (true) {
            skipWhitespace()
            if (peek() != '"') error("Expected string key at $index")
            val key = readString()
            skipWhitespace()
            if (peek() != ':') error("Expected ':' at $index")
            index++
            fields[key] = readValue()
            skipWhitespace()
            when (peek()) {
                ',' -> index++
                '}' -> {
                    index++
                    return JsonValue.Obj(fields)
                }
                else -> error("Expected ',' or '}' at $index")
            }
        }
    }

    private fun readArray(): JsonValue.Arr {
        index++
        skipWhitespace()
        val items = mutableListOf<JsonValue>()
        if (peek() == ']') {
            index++
            return JsonValue.Arr(items)
        }
        while (true) {
            items += readValue()
            skipWhitespace()
            when (peek()) {
                ',' -> index++
                ']' -> {
                    index++
                    return JsonValue.Arr(items)
                }
                else -> error("Expected ',' or ']' at $index")
            }
        }
    }

    private fun readString(): String {
        index++
        val sb = StringBuilder()
        while (index < input.length) {
            val ch = input[index++]
            when (ch) {
                '"' -> return sb.toString()
                '\\' -> {
                    if (index >= input.length) error("Unterminated escape")
                    when (val esc = input[index++]) {
                        '"', '\\', '/' -> sb.append(esc)
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (index + 4 > input.length) error("Incomplete unicode escape")
                            val code = input.substring(index, index + 4).toInt(16)
                            sb.append(code.toChar())
                            index += 4
                        }
                        else -> error("Invalid escape \\$esc")
                    }
                }
                else -> sb.append(ch)
            }
        }
        error("Unterminated string")
    }

    private fun readNumber(): JsonValue.Num {
        val start = index
        if (peek() == '-') index++
        while (index < input.length && input[index] in '0'..'9') index++
        if (peek() == '.') {
            index++
            while (index < input.length && input[index] in '0'..'9') index++
        }
        if (peek() == 'e' || peek() == 'E') {
            index++
            if (peek() == '+' || peek() == '-') index++
            while (index < input.length && input[index] in '0'..'9') index++
        }
        return JsonValue.Num(input.substring(start, index).toDouble())
    }

    private fun expectLiteral(literal: String) {
        if (!input.regionMatches(index, literal, 0, literal.length)) {
            error("Expected $literal at $index")
        }
        index += literal.length
    }

    private fun skipWhitespace() {
        while (index < input.length && input[index] in " \t\r\n") {
            index++
        }
    }

    private fun peek(): Char? = input.getOrNull(index)
}
