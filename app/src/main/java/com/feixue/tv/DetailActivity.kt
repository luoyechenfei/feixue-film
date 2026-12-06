package com.feixue.tv

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import coil.load
import com.feixue.tv.data.local.FavoriteStore
import com.feixue.tv.data.model.VodDto
import com.feixue.tv.data.repository.VodRepository
import com.feixue.tv.data.source.SourceManager
import com.feixue.tv.databinding.ActivityDetailBinding
import com.feixue.tv.player.PlaySource
import com.feixue.tv.player.PlaySourceParser
import com.feixue.tv.player.PlaybackAccess
import com.feixue.tv.player.SourceAccount
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class DetailActivity : ComponentActivity() {
    private lateinit var binding: ActivityDetailBinding
    private val repository by lazy {
        VodRepository(SourceManager.byId(intent.getStringExtra(EXTRA_SOURCE_ID).orEmpty()))
    }
    private lateinit var episodeAdapter: TextOptionAdapter

    private var sources: List<PlaySource> = emptyList()
    private var currentVod: VodDto? = null
    private var selectedSourceIndex = 0
    private var selectedEpisodeIndex = 0
    private var playRequest: Job? = null
    private var resumeSelectionAfterLogin = false
    private var reversed = false

    private val vodId: Int get() = intent.getIntExtra(EXTRA_VOD_ID, 0)
    private val sourceId: String get() = intent.getStringExtra(EXTRA_SOURCE_ID).orEmpty()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)

        episodeAdapter = TextOptionAdapter { id, _ ->
            selectedEpisodeIndex = id
            playSelected()
        }
        binding.episodeList.apply {
            layoutManager = GridLayoutManager(this@DetailActivity, 8)
            adapter = episodeAdapter
        }

        binding.backButton.setOnClickListener { finish() }
        binding.detailState.setOnClickListener { loadDetail() }
        binding.quickSearchButton.setOnClickListener {
            SearchActivity.start(this, currentVod?.vodName.orEmpty())
        }
        binding.reverseButton.setOnClickListener {
            reversed = !reversed
            binding.reverseButton.text = if (reversed) "正序" else "倒序"
            refreshEpisodes()
        }
        binding.favoriteButton.setOnClickListener {
            val vod = currentVod ?: return@setOnClickListener
            val favored = FavoriteStore.toggle(
                this,
                FavoriteStore.Item(
                    vodId = vod.vodId,
                    sourceId = sourceId,
                    name = vod.vodName.orEmpty(),
                    pic = vod.vodPic.orEmpty(),
                    remark = vod.vodRemarks.orEmpty(),
                ),
            )
            updateFavoriteButton()
            Toast.makeText(this, if (favored) "已加入收藏" else "已取消收藏", Toast.LENGTH_SHORT).show()
        }
        binding.introButton.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle(currentVod?.vodName.orEmpty())
                .setMessage(currentVod?.let { plainDescription(it) } ?: "暂无剧情简介")
                .setPositiveButton("关闭", null)
                .show()
        }

        loadDetail()
    }

    override fun onResume() {
        super.onResume()
        if (resumeSelectionAfterLogin) {
            resumeSelectionAfterLogin = false
            if (PlaybackAccess.isAuthorized) playSelected()
        }
    }

    private fun loadDetail() {
        binding.detailProgress.visibility = View.VISIBLE
        binding.detailState.visibility = View.GONE
        binding.detailContent.visibility = View.GONE

        lifecycleScope.launch {
            try {
                val vod = repository.detail(vodId) ?: throw IllegalStateException("未找到影片详情")
                val source = SourceManager.byId(sourceId) ?: SourceManager.active()
                val lines = if (source.builtin) {
                    try {
                        SourceAccount.catalog(vodId)
                    } catch (error: kotlinx.coroutines.CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        emptyList()
                    }
                } else {
                    emptyList()
                }
                val visibleLines = lines.ifEmpty {
                    PlaySourceParser.parse(vod).map { line ->
                        line.copy(episodes = line.episodes.map { it.copy(url = "") })
                    }
                }
                if (!isFinishing) renderDetail(vod, visibleLines)
            } catch (error: Exception) {
                if (!isFinishing) {
                    binding.detailState.text = "详情加载失败，点击重试"
                    binding.detailState.visibility = View.VISIBLE
                }
            } finally {
                binding.detailProgress.visibility = View.GONE
            }
        }
    }

    private fun renderDetail(vod: VodDto, lines: List<PlaySource>) {
        currentVod = vod
        binding.detailContent.visibility = View.VISIBLE
        binding.detailTitle.text = vod.vodName?.takeIf { it.isNotBlank() } ?: "未命名影片"
        val displaySource = vod.sourceName.ifBlank {
            SourceManager.byId(sourceId)?.name ?: SourceManager.active().name
        }
        binding.sourceMetaText.text = buildString {
            append("来源：").append(displaySource)
            append("  年份：").append(vod.vodYear?.takeIf { it.isNotBlank() } ?: "-")
            append("  地区：").append(vod.vodArea?.takeIf { it.isNotBlank() } ?: "-")
        }
        binding.actorText.text = "演员：${vod.vodActor?.takeIf { it.isNotBlank() } ?: "暂无"}"
        binding.directorText.text = "导演：${vod.vodDirector?.takeIf { it.isNotBlank() } ?: "暂无"}"
        binding.descriptionText.text = "内容简介：${plainDescription(vod)}"

        binding.detailPoster.load(vod.vodPic?.takeIf { it.isNotBlank() }) {
            placeholder(R.drawable.bg_poster_placeholder)
            error(R.drawable.bg_poster_placeholder)
            fallback(R.drawable.bg_poster_placeholder)
            crossfade(true)
        }
        updateFavoriteButton()

        sources = lines
        if (sources.isEmpty()) {
            binding.episodeTitle.text = "片源暂未提供线路或剧集"
            renderSourceTabs()
            episodeAdapter.setItems(emptyList())
            return
        }

        selectedSourceIndex = 0
        renderSourceTabs()
        selectSource(selectedSourceIndex)
    }

    private fun renderSourceTabs() {
        binding.sourceTabs.removeAllViews()
        sources.forEachIndexed { index, source ->
            val selected = index == selectedSourceIndex
            val tab = TextView(this).apply {
                text = source.name
                textSize = 14f
                setPadding(dp(14), dp(7), dp(14), dp(7))
                background = ContextCompat.getDrawable(this@DetailActivity, R.drawable.bg_source_tab)
                setTextColor(ContextCompat.getColorStateList(this@DetailActivity, R.color.source_tab_text))
                isFocusable = true
                isClickable = true
                isSelected = selected
                installFocusTrail(1.04f)
                setOnClickListener {
                    selectSource(index)
                }
            }
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = dp(10) }
            binding.sourceTabs.addView(tab, params)
        }
    }

    private fun selectSource(index: Int) {
        val source = sources.getOrNull(index) ?: return
        selectedSourceIndex = index
        selectedEpisodeIndex = selectedEpisodeIndex.coerceIn(0, source.episodes.lastIndex)
        sources.forEachIndexed { tabIndex, tabSource ->
            val tab = binding.sourceTabs.getChildAt(tabIndex) as TextView
            tab.isSelected = tabIndex == index
            tab.text = tabSource.name
        }
        binding.episodeTitle.text = "选集（${source.name} · ${source.episodes.size} 集）"
        refreshEpisodes()
    }

    private fun refreshEpisodes() {
        val source = sources.getOrNull(selectedSourceIndex) ?: return
        val items = source.episodes.mapIndexed { index, episode -> index to episode.name }
        episodeAdapter.setItems(if (reversed) items.reversed() else items, selectedEpisodeIndex)
    }

    private fun updateFavoriteButton() {
        binding.favoriteButton.text = if (FavoriteStore.contains(this, vodId, sourceId)) {
            "已收藏"
        } else {
            "加入收藏"
        }
    }

    private fun playSelected() {
        if (playRequest?.isActive == true) return
        val source = sources.getOrNull(selectedSourceIndex) ?: return
        val episode = source.episodes.getOrNull(selectedEpisodeIndex) ?: return
        if (!PlaybackAccess.isAuthorized) {
            resumeSelectionAfterLogin = true
            PlaybackAccess.requireAuthorization(this)
            return
        }
        if (!(SourceManager.byId(sourceId) ?: SourceManager.active()).builtin) {
            Toast.makeText(this, "此片源尚未接入网站播放鉴权", Toast.LENGTH_LONG).show()
            return
        }
        playRequest = lifecycleScope.launch {
            try {
                val url = SourceAccount.authorize(vodId, source.sourceNumber, episode.episodeNumber)
                val authorized = source.copy(episodes = listOf(episode.copy(url = url)))
                startActivity(
                    PlayerActivity.createIntent(
                        this@DetailActivity, currentVod?.vodName.orEmpty(), authorized, 0,
                        vodId = vodId, sourceId = sourceId, pic = currentVod?.vodPic.orEmpty(),
                    ),
                )
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                if (!PlaybackAccess.isAuthorized) {
                    resumeSelectionAfterLogin = true
                    PlaybackAccess.requireAuthorization(this@DetailActivity)
                } else {
                    Toast.makeText(this@DetailActivity, error.message ?: "源站授权失败", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun plainDescription(vod: VodDto): String {
        val raw = vod.vodContent?.takeIf { it.isNotBlank() } ?: return "暂无剧情简介"
        return androidx.core.text.HtmlCompat
            .fromHtml(raw, androidx.core.text.HtmlCompat.FROM_HTML_MODE_LEGACY)
            .toString().trim()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val EXTRA_VOD_ID = "vod_id"
        private const val EXTRA_SOURCE_ID = "source_id"

        fun start(context: Context, vodId: Int, sourceId: String = "") {
            context.startActivity(
                Intent(context, DetailActivity::class.java).apply {
                    putExtra(EXTRA_VOD_ID, vodId)
                    putExtra(EXTRA_SOURCE_ID, sourceId)
                },
            )
        }
    }
}
