package com.discflightschool.app.ui.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.discflightschool.app.ui.components.AppTopBar
import com.discflightschool.app.ui.components.readableWidth

/**
 * The canonical privacy policy copy.
 *
 * Kept as data rather than markup so the public copy in
 * `docs/privacy-policy.md`, which Google Play links to, can be checked
 * against it: PrivacyPolicyTest fails when the two differ.
 */
object PrivacyPolicy {

    const val LAST_UPDATED = "December 2026"

    const val INTRO = "Disc Flight School is a coaching and analysis tool. This policy " +
        "explains what the app accesses on your device, what it sends elsewhere, and " +
        "what choices you have."

    data class Section(val title: String, val body: String)

    val SECTIONS = listOf(
        Section(
            title = "Camera and photo library access",
            body = "Disc Flight School does not request the Android camera permission. " +
                "When you record a throw for Form Coach, the app opens your device's " +
                "system camera app, which handles its own camera and microphone " +
                "permissions and saves the clip into the app's private storage. The app " +
                "uses the system photo picker so you can choose an existing video. " +
                "Recorded video, extracted frames, and analysis results stay on your device.",
        ),
        Section(
            title = "On-device analysis and SDK diagnostics",
            body = "Pose detection (Form Coach) runs on your device using Google ML Kit " +
                "Pose Detection Accurate, bundled with the app, and disc flight tracking " +
                "runs 100% locally on your device using Android media decoding and " +
                "on-device motion tracking. Your video, frames, and flight paths are " +
                "never sent to a server for analysis. As part of Google Play Services, " +
                "ML Kit may transmit limited diagnostic metrics and an installation " +
                "identifier (such as API latency, model status, and error codes) to Google " +
                "for reliability and performance monitoring. " +
                "Questions you ask in the Knowledge Base are answered from the research " +
                "bundled with the app and never leave your device.",
        ),
        Section(
            title = "Training data from earlier versions",
            body = "Earlier versions of the app let you opt in to uploading still frames " +
                "from flight tracking to the Disc Flight School training server, to help " +
                "improve a disc-detection model. This version doesn't collect or upload " +
                "training data. Frames uploaded from an earlier version remain on the " +
                "training server until you ask for them to be deleted (see Contact).",
        ),
        Section(
            title = "What we don't collect",
            body = "Disc Flight School has no account system, no login, no advertising " +
                "SDKs, and no custom analytics added by us. We don't collect your name, " +
                "email, or location, and we don't track you across other apps or websites.",
        ),
        Section(
            title = "Data retention and deletion",
            body = "Locally imported videos are copied into the app's private storage " +
                "and remain there until you delete them in Form Coach (via Stored " +
                "videos), clear the app's storage in Android settings, or uninstall the " +
                "app. Throw history, flight paths, your Personal Bag, and round history " +
                "stay on your device until you delete them in-app, clear app storage, or " +
                "uninstall the app.",
        ),
        Section(
            title = "Contact",
            body = "Questions or requests about this policy, including requests to delete " +
                "previously uploaded training data, can be sent by email to " +
                "comfreak455@gmail.com.",
        ),
    )
}

@Composable
fun PrivacyPolicyScreen(onBack: () -> Unit) {
    Scaffold(topBar = { AppTopBar(title = "Privacy policy", onBack = onBack) }) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .readableWidth()
                .padding(16.dp),
        ) {
            Text(
                "Last updated: ${PrivacyPolicy.LAST_UPDATED}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            Text(PrivacyPolicy.INTRO, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(24.dp))

            PrivacyPolicy.SECTIONS.forEach { section ->
                Text(
                    section.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(6.dp))
                Text(section.body, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(20.dp))
            }
        }
    }
}
