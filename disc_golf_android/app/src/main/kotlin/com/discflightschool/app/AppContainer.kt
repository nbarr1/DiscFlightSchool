package com.discflightschool.app

import android.content.Context
import com.discflightschool.app.data.AssetContent
import com.discflightschool.app.data.DiscCatalogRepository
import com.discflightschool.app.data.GzipFileThrowDetailStore
import com.discflightschool.app.data.KnowledgeBaseRepository
import com.discflightschool.app.data.ProBaselineRepository
import com.discflightschool.app.data.SharedPreferencesStore
import com.discflightschool.app.data.VideoLibrary
import com.discflightschool.app.detection.FlightTrackerEngine
import com.discflightschool.app.detection.HybridDiscDetectorBackend
import com.discflightschool.app.pose.PostureAnalyzer
import com.discflightschool.app.pose.ThrowerMaskExtractor
import com.discflightschool.app.ui.WorkbenchState
import com.discflightschool.app.ui.screens.roulette.RoundPlayState
import com.discflightschool.app.video.FrameExtractor
import com.discflightschool.app.video.SequentialFrameDecoder
import com.discflightschool.core.data.AppPreferences
import com.discflightschool.core.data.BagRepository
import com.discflightschool.core.data.FormHistoryRepository
import com.discflightschool.core.data.RouletteHistoryRepository
import com.discflightschool.core.data.ScoringRepository
import com.discflightschool.core.data.ThrowSessionRepository
import java.io.File

/**
 * The app's long-lived objects, built once and shared by every screen.
 *
 * Deliberately a plain container rather than a dependency-injection framework:
 * there are a dozen singletons and one lifetime, and a graph that can be read
 * top to bottom is worth more here than the wiring a framework would save.
 *
 * The pose analyzer and thrower mask segmenter hold native ML Kit resources,
 * so they live here rather than in a screen's ViewModel — a screen that
 * disposed the shared detector would break analysis for the rest of the session.
 */
class AppContainer(context: Context) {

    private val appContext = context.applicationContext

    private val preferencesStore = SharedPreferencesStore(
        appContext.getSharedPreferences("disc_flight_school", Context.MODE_PRIVATE),
    )

    val appPreferences = AppPreferences(preferencesStore)

    val scoringRepository = ScoringRepository(preferencesStore)
    val formHistoryRepository = FormHistoryRepository(preferencesStore)
    val rouletteHistoryRepository = RouletteHistoryRepository(preferencesStore)
    val bagRepository = BagRepository(preferencesStore)

    private val throwDetailStore = GzipFileThrowDetailStore(File(appContext.filesDir, "throws"))
    val throwSessionRepository = ThrowSessionRepository(
        indexStore = preferencesStore,
        detailStore = throwDetailStore,
    ).also {
        it.migrateLegacyFormHistoryIfNeeded(formHistoryRepository.sessions.value)
    }

    private val assets = AssetContent(appContext)

    val knowledgeBaseRepository = KnowledgeBaseRepository(assets)
    val proBaselineRepository = ProBaselineRepository(assets)
    val discCatalogRepository = DiscCatalogRepository(assets)

    val frameExtractor = FrameExtractor()
    val sequentialFrameDecoder = SequentialFrameDecoder()
    val videoLibrary = VideoLibrary(appContext)

    val postureAnalyzer = PostureAnalyzer(frameExtractor)
    val throwerMaskExtractor = ThrowerMaskExtractor()
    val flightTrackerEngine = FlightTrackerEngine(
        frameSource = sequentialFrameDecoder,
        backendFactory = { HybridDiscDetectorBackend.forContext(appContext) },
        maskExtractor = throwerMaskExtractor,
    )

    /** The clip being worked on, shared across the screens of one flow. */
    val workbench = WorkbenchState(preferencesStore)
    val roundPlayState = RoundPlayState(scoringRepository)

    /** Releases the native resources held for the life of the process. */
    fun shutdown() {
        postureAnalyzer.close()
        throwerMaskExtractor.close()
    }
}
