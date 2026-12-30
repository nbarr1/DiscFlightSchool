package com.discflightschool.app.data

import android.content.Context
import android.util.Log
import com.discflightschool.core.baseline.ProBaselineDatabase
import com.discflightschool.core.knowledge.KnowledgeSearch
import com.discflightschool.core.model.DiscCatalog
import com.discflightschool.core.model.KBArticle
import com.discflightschool.core.model.KBCategory
import com.discflightschool.core.model.KBStudy
import com.discflightschool.core.model.KnowledgeBaseContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** Reads the JSON bundled in the APK. */
class AssetContent(private val context: Context) {

    suspend fun readText(path: String): String = withContext(Dispatchers.IO) {
        context.assets.open(path).bufferedReader().use { it.readText() }
    }

    companion object {
        const val KNOWLEDGE_BASE = "data/knowledge_base.json"
        const val PRO_BASELINE = "data/pro_baseline_db.json"
        const val DISC_CATALOG = "data/disc_catalog.json"
    }
}

/** The bundled research library, parsed once on first use. */
class KnowledgeBaseRepository(private val assets: AssetContent) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val loadMutex = Mutex()

    private val _content = MutableStateFlow(KnowledgeBaseContent())
    val content: StateFlow<KnowledgeBaseContent> = _content.asStateFlow()

    private val _isLoaded = MutableStateFlow(false)
    val isLoaded: StateFlow<Boolean> = _isLoaded.asStateFlow()

    private val _loadError = MutableStateFlow<String?>(null)
    val loadError: StateFlow<String?> = _loadError.asStateFlow()

    val studies: List<KBStudy> get() = _content.value.studies
    val articles: List<KBArticle> get() = _content.value.articles
    val categories: List<KBCategory> get() = _content.value.categories

    suspend fun load() {
        if (_isLoaded.value) return
        loadMutex.withLock {
            if (_isLoaded.value) return
            _loadError.value = null
            runCatching {
                json.decodeFromString(
                    KnowledgeBaseContent.serializer(),
                    assets.readText(AssetContent.KNOWLEDGE_BASE),
                )
            }.onSuccess {
                _content.value = it
                _isLoaded.value = true
            }.onFailure {
                Log.e(TAG, "Could not read the bundled knowledge base", it)
                _loadError.value = "Could not load the research library."
            }
        }
    }

    fun articles(category: String? = null, type: String? = null): List<KBArticle> =
        articles.filter { article ->
            (category == null || article.category == category) &&
                (type == null || article.type == type)
        }

    fun articleCount(categoryId: String): Int = articles.count { it.category == categoryId }

    /** How many distinct studies the articles in a category cite. */
    fun studyCount(categoryId: String): Int = articles
        .filter { it.category == categoryId }
        .flatMap { it.sourceIds }
        .toSet()
        .size

    fun randomTip(): KBArticle? = articles.filter { it.isTip }.randomOrNull()

    fun study(id: String): KBStudy? = studies.firstOrNull { it.id == id }

    fun searchLocal(query: String): String =
        KnowledgeSearch.searchLocal(query, articles, studies)

    private companion object {
        const val TAG = "KnowledgeBaseRepository"
    }
}

/** The bundled pro baseline database, parsed on first use. */
class ProBaselineRepository(private val assets: AssetContent) {

    private val loadMutex = Mutex()
    private var database: ProBaselineDatabase? = null

    suspend fun database(): ProBaselineDatabase? {
        database?.let { return it }
        return loadMutex.withLock {
            database ?: runCatching {
                ProBaselineDatabase.parse(assets.readText(AssetContent.PRO_BASELINE))
            }.onFailure {
                Log.e(TAG, "Could not read the bundled pro baseline database", it)
            }.getOrNull()?.also { database = it }
        }
    }

    private companion object {
        const val TAG = "ProBaselineRepository"
    }
}

/** The bundled offline disc catalog, parsed once on first use. */
class DiscCatalogRepository(private val assets: AssetContent) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val loadMutex = Mutex()

    private val _catalog = MutableStateFlow(DiscCatalog())
    val catalog: StateFlow<DiscCatalog> = _catalog.asStateFlow()

    private val _isLoaded = MutableStateFlow(false)
    val isLoaded: StateFlow<Boolean> = _isLoaded.asStateFlow()

    private val _loadError = MutableStateFlow<String?>(null)
    val loadError: StateFlow<String?> = _loadError.asStateFlow()

    suspend fun load(): DiscCatalog {
        if (_isLoaded.value) return _catalog.value
        return loadMutex.withLock {
            if (_isLoaded.value) return@withLock _catalog.value
            _loadError.value = null
            runCatching {
                json.decodeFromString(
                    DiscCatalog.serializer(),
                    assets.readText(AssetContent.DISC_CATALOG),
                )
            }.onSuccess {
                _catalog.value = it
                _isLoaded.value = true
            }.onFailure {
                Log.e(TAG, "Could not read the bundled disc catalog", it)
                _loadError.value = "Could not load the disc catalog."
            }.getOrDefault(_catalog.value)
        }
    }

    private companion object {
        const val TAG = "DiscCatalogRepository"
    }
}
