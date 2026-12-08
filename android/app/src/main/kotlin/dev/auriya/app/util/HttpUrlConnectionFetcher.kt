package dev.auriya.app.util

import coil3.ImageLoader
import coil3.Uri
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.disk.DiskCache
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.Buffer
import okio.FileSystem
import okio.buffer
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class HttpUrlConnectionFetcher(
    private val url: String,
    private val diskCacheKey: String = url,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    private val allowDiskRead: Boolean = true,
    private val allowDiskWrite: Boolean = true,
    private val allowNetwork: Boolean = true,
    private val diskCache: DiskCache? = null,
    private val connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
    private val readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
) : Fetcher {
    override suspend fun fetch(): FetchResult? =
        withContext(Dispatchers.IO) {
            if (allowDiskRead) {
                diskCache?.openSnapshot(diskCacheKey)?.let { snapshot ->
                    return@withContext SourceFetchResult(
                        source =
                            ImageSource(
                                file = snapshot.data,
                                fileSystem = fileSystem,
                                diskCacheKey = diskCacheKey,
                                closeable = snapshot,
                            ),
                        mimeType = readCachedMimeType(snapshot),
                        dataSource = DataSource.DISK,
                    )
                }
            }

            if (!allowNetwork) {
                throw IOException("Network fetch disallowed by cache policy for $url")
            }

            executeWithRedirects(url)
        }

    private fun executeWithRedirects(initialUrl: String): SourceFetchResult {
        var currentUrl = initialUrl
        for (redirectCount in 0..MAX_REDIRECTS) {
            val connection =
                (URL(currentUrl).openConnection() as? HttpURLConnection)
                    ?: throw IOException("Unsupported connection type for $currentUrl")
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = connectTimeoutMs
                connection.readTimeout = readTimeoutMs
                connection.requestMethod = "GET"
                connection.connect()

                val code = connection.responseCode
                if (code in REDIRECT_CODES) {
                    val location =
                        connection.getHeaderField("Location")
                            ?: throw IOException("HTTP $code missing Location header for $currentUrl")
                    currentUrl = URL(URL(currentUrl), location).toString()
                    continue
                }
                if (code !in 200..299) {
                    throw IOException("HTTP $code fetching $currentUrl")
                }

                val mimeType =
                    connection.contentType
                        ?.substringBefore(';')
                        ?.trim()
                        ?.ifEmpty { null }

                connection.inputStream.use { stream ->
                    if (allowDiskWrite && diskCache != null) {
                        val editor = diskCache.openEditor(diskCacheKey)
                        if (editor != null) {
                            try {
                                fileSystem.sink(editor.data).buffer().use { sink ->
                                    val chunk = ByteArray(8192)
                                    while (true) {
                                        val read = stream.read(chunk)
                                        if (read == -1) break
                                        sink.write(chunk, 0, read)
                                    }
                                }
                                if (mimeType != null) {
                                    fileSystem.sink(editor.metadata).buffer().use { metaSink ->
                                        metaSink.writeUtf8(mimeType)
                                    }
                                }
                                val snapshot = editor.commitAndOpenSnapshot()
                                if (snapshot != null) {
                                    return SourceFetchResult(
                                        source =
                                            ImageSource(
                                                file = snapshot.data,
                                                fileSystem = fileSystem,
                                                diskCacheKey = diskCacheKey,
                                                closeable = snapshot,
                                            ),
                                        mimeType = mimeType,
                                        dataSource = DataSource.NETWORK,
                                    )
                                }
                            } catch (t: Throwable) {
                                editor.abort()
                                throw t
                            }
                        }
                    }

                    val buffer = Buffer().readFrom(stream)
                    return SourceFetchResult(
                        source = ImageSource(source = buffer, fileSystem = fileSystem),
                        mimeType = mimeType,
                        dataSource = DataSource.NETWORK,
                    )
                }
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("Too many redirects ($MAX_REDIRECTS) fetching $url")
    }

    private fun readCachedMimeType(snapshot: DiskCache.Snapshot): String? =
        runCatching {
            if (!fileSystem.exists(snapshot.metadata)) return@runCatching null
            fileSystem.read(snapshot.metadata) { readUtf8().trim().ifEmpty { null } }
        }.getOrNull()

    class Factory : Fetcher.Factory<Uri> {
        override fun create(
            data: Uri,
            options: Options,
            imageLoader: ImageLoader,
        ): Fetcher? {
            val scheme = data.scheme?.lowercase() ?: return null
            if (scheme != "http" && scheme != "https") return null
            val url = data.toString()
            return HttpUrlConnectionFetcher(
                url = url,
                diskCacheKey = options.diskCacheKey ?: url,
                fileSystem = options.fileSystem,
                allowDiskRead = options.diskCachePolicy.readEnabled,
                allowDiskWrite = options.diskCachePolicy.writeEnabled,
                allowNetwork = options.networkCachePolicy.readEnabled,
                diskCache = imageLoader.diskCache,
            )
        }
    }

    private companion object {
        const val MAX_REDIRECTS = 5
        const val DEFAULT_CONNECT_TIMEOUT_MS = 10_000
        const val DEFAULT_READ_TIMEOUT_MS = 15_000
        val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
    }
}
