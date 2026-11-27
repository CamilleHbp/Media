package ac.mdiq.podcini.ui.screens

import ac.mdiq.podcini.R
import ac.mdiq.podcini.shared.FeedSearchResult
import ac.mdiq.podcini.shared.PodciniHttpClient.getKtorClient
import ac.mdiq.podcini.storage.database.appAttribsFlow
import ac.mdiq.podcini.storage.database.upsertBlk
import ac.mdiq.podcini.ui.compose.ArchiveChoiceDialog
import ac.mdiq.podcini.ui.compose.ArchiveEmpty
import ac.mdiq.podcini.ui.compose.ArchiveTopBar
import ac.mdiq.podcini.ui.compose.OnlineFeedItem
import ac.mdiq.podcini.utils.UserError
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.text.Collator
import java.util.Locale

class DiscoveryVM : ViewModel() {
    var countryCode by mutableStateOf(appAttribsFlow!!.value.topChartCountryCode
        .takeIf { it in Locale.getISOCountries() } ?: Locale.getDefault().country.ifBlank { "US" })
        private set
    var genre by mutableIntStateOf(0)
        private set
    var results by mutableStateOf(emptyList<FeedSearchResult>())
        private set
    var loading by mutableStateOf(true)
        private set
    var failed by mutableStateOf(false)
        private set
    private var request: Job? = null

    init { load() }

    fun selectCountry(code: String) {
        if (code == countryCode) return
        countryCode = code
        upsertBlk(appAttribsFlow!!.value) { it.topChartCountryCode = code }
        load()
    }

    fun selectGenre(value: Int) {
        if (value == genre) return
        genre = value
        load()
    }

    fun load() {
        request?.cancel()
        loading = true
        failed = false
        results = emptyList()
        val category = if (genre == 0) "" else "/genre=$genre"
        val url = "https://itunes.apple.com/$countryCode/rss/toppodcasts/limit=$NUM_OF_TOP_PODCASTS$category/json"
        request = viewModelScope.launch {
            try {
                results = withContext(Dispatchers.IO) {
                    val response = getKtorClient().get(url) { header(HttpHeaders.CacheControl, "max-stale=86400") }
                    if (!response.status.isSuccess()) throw IOException("Apple chart HTTP ${response.status.value}")
                    parseFeed(response.bodyAsText()).take(NUM_OF_TOP_PODCASTS)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                failed = true
                UserError.Search.report(TAG, "Podcast chart", e, background = true)
            }
            loading = false
        }
    }
}

@Throws(JSONException::class)
private fun parseFeed(jsonString: String): List<FeedSearchResult> {
    @Throws(JSONException::class)
    fun fromItunesToplist(json: JSONObject): FeedSearchResult {
        val title = json.optJSONObject("im:name")?.optString("label")?.takeIf { it.isNotBlank() }
            ?: json.getJSONObject("title").getString("label")
        var imageUrl: String? = null
        val images = json.getJSONArray("im:image")
        var i = 0
        while (imageUrl == null && i < images.length()) {
            val image = images.getJSONObject(i)
            val height = image.getJSONObject("attributes").getString("height")
            if (height.toInt() >= 100) imageUrl = image.getString("label")
            i++
        }
        val feedUrl = "https://itunes.apple.com/lookup?id=" + json.getJSONObject("id").getJSONObject("attributes").getString("im:id")

        var author: String? = null
        try { author = json.getJSONObject("im:artist").getString("label") } catch (e: Exception) {/* Some feeds have empty artist */ }
        return FeedSearchResult(title, imageUrl, feedUrl, author, null, null, -1, "Toplist")
    }

    val result = JSONObject(jsonString)
    val feed: JSONObject
    val entries: JSONArray
    try {
        feed = result.getJSONObject("feed")
        entries = feed.getJSONArray("entry")
    } catch (_: JSONException) { return mutableListOf() }
    val results: MutableList<FeedSearchResult> = mutableListOf()
    for (i in 0 until entries.length()) {
        val json = entries.getJSONObject(i)
        results.add(fromItunesToplist(json))
    }
    return results
}

@Composable
fun TopChartScreen() {
    val vm: DiscoveryVM = viewModel()
    val locale = LocalConfiguration.current.locales[0]
    val countries = remember(locale) {
        val collator = Collator.getInstance(locale)
        Locale.getISOCountries().map { code ->
            code to Locale.Builder().setRegion(code).build().getDisplayCountry(locale)
        }.sortedWith { a, b -> collator.compare(a.second, b.second) }
    }
    val countryIndex = countries.indexOfFirst { it.first == vm.countryCode }
    val genreLabels = genres.keys.map { stringResource(it) }
    val genreIndex = genres.values.indexOf(vm.genre)
    var picker by rememberSaveable { mutableStateOf<String?>(null) }
    if (picker == "country") {
        ArchiveChoiceDialog(stringResource(R.string.select_country), countries.map { it.second }, countryIndex,
            onDismiss = { picker = null }) { index -> picker = null; vm.selectCountry(countries[index].first) }
    } else if (picker == "genre") {
        ArchiveChoiceDialog(stringResource(R.string.ux_choose_genre), genreLabels, genreIndex,
            onDismiss = { picker = null }) { index -> picker = null; vm.selectGenre(genres.values.elementAt(index)) }
    }
    Scaffold(contentWindowInsets = WindowInsets(0, 0, 0, 0), topBar = {
        ArchiveTopBar(stringResource(R.string.top_chart), back = true)
    }) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 720.dp).fillMaxSize()) {
                FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { picker = "genre" }) {
                        Text(genreLabels[genreIndex])
                        Icon(Icons.Default.ArrowDropDown, stringResource(R.string.ux_choose_genre))
                    }
                    OutlinedButton(onClick = { picker = "country" }) {
                        Text(countries.getOrNull(countryIndex)?.second ?: vm.countryCode)
                        Icon(Icons.Default.ArrowDropDown, stringResource(R.string.select_country))
                    }
                }
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    when {
                        vm.loading -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
                        vm.failed -> ArchiveEmpty(R.string.chart_unavailable, R.string.chart_retry_hint, R.string.archive_retry, onAction = vm::load)
                        vm.results.isEmpty() -> ArchiveEmpty(R.string.chart_empty, R.string.chart_empty_hint)
                        else -> LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(vm.results) { OnlineFeedItem(it) }
                        }
                    }
                }
                Text(stringResource(R.string.search_powered_by, "Apple"), Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private val genres: LinkedHashMap<Int, Int> = linkedMapOf(
    R.string.All to 0,
    R.string.Arts to 1301,
    R.string.Business to 1321,
    R.string.Comedy to 1303,
    R.string.Education to 1304,
    R.string.Fiction to 1514,
    R.string.Government to 1500,
    R.string.History to 1307,
    R.string.Health_Fitness to 1306,
    R.string.Kids_Family to 1305,
    R.string.Leisure to 1324,
    R.string.Music to 1311,
    R.string.News to 1312,
    R.string.Religion_Spirituality to 1322,
    R.string.Science to 1315,
    R.string.Society_Culture to 1325,
    R.string.Sports to 1316,
    R.string.Technology to 1318,
    R.string.True_Crime to 1488,
    R.string.TV_Film to 1309,
)

private const val TAG = "DiscoveryScreen"
private const val NUM_OF_TOP_PODCASTS = 100

