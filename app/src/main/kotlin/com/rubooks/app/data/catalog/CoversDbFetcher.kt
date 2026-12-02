package com.rubooks.app.data.catalog

import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.key.Keyer
import coil3.request.Options
import com.rubooks.app.data.model.CoversDbKey
import okio.Buffer
import okio.FileSystem

class CoversDbKeyer(
    private val catalogRepository: CatalogRepository,
) : Keyer<CoversDbKey> {
    override fun key(data: CoversDbKey, options: Options): String =
        "covers_db:${catalogRepository.coversCacheVersion}:${data.topicId}"
}

class CoversDbFetcher(
    private val topicId: String,
    private val catalogRepository: CatalogRepository,
) : Fetcher {
    override suspend fun fetch(): FetchResult? {
        val bytes = catalogRepository.getCoverBytes(topicId) ?: return null
        if (bytes.isEmpty()) return null
        val buffer = Buffer().write(bytes)
        return SourceFetchResult(
            source = ImageSource(source = buffer, fileSystem = FileSystem.SYSTEM),
            mimeType = "image/webp",
            dataSource = DataSource.DISK,
        )
    }

    class Factory(
        private val catalogRepository: CatalogRepository,
    ) : Fetcher.Factory<CoversDbKey> {
        override fun create(
            data: CoversDbKey,
            options: Options,
            imageLoader: ImageLoader,
        ): Fetcher = CoversDbFetcher(data.topicId, catalogRepository)
    }
}
