package com.feixue.tv.player

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.Util
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import java.io.File

internal class PlaybackMediaSources(context: Context) {
    private val appContext = context.applicationContext
    private val upstream = DefaultDataSource.Factory(
        appContext,
        DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(8_000)
            .setReadTimeoutMs(12_000),
    )

    // Initialize on the player's loading thread, when it first opens media.
    private val cache by lazy {
        runCatching {
            SimpleCache(
                File(appContext.cacheDir, "media-segments"),
                LeastRecentlyUsedCacheEvictor(CACHE_BYTES),
                StandaloneDatabaseProvider(appContext),
            )
        }.getOrNull()
    }

    private val cachedMedia = ResolvingDataSource.Factory(DataSource.Factory {
        val mediaCache = cache ?: return@Factory upstream.createDataSource()
        CacheDataSource.Factory()
            .setCache(mediaCache)
            .setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .createDataSource()
    }) { spec ->
        spec.buildUpon().setFlags(spec.flags or DataSpec.FLAG_DONT_CACHE_IF_LENGTH_UNKNOWN).build()
    }

    private val hls = HlsMediaSource.Factory { type ->
        // Playlists and key requests must reach the origin on every load.
        when (type) {
            C.DATA_TYPE_MEDIA, C.DATA_TYPE_MEDIA_INITIALIZATION -> cachedMedia.createDataSource()
            else -> upstream.createDataSource()
        }
    }

    private val other = DefaultMediaSourceFactory(cachedMedia)

    fun create(url: String): MediaSource {
        val item = MediaItem.fromUri(url)
        val uri = checkNotNull(item.localConfiguration).uri
        return if (Util.inferContentType(uri) == C.CONTENT_TYPE_HLS) {
            hls.createMediaSource(item)
        } else {
            other.createMediaSource(item)
        }
    }

    private companion object {
        const val CACHE_BYTES = 192L * 1024 * 1024
    }
}
