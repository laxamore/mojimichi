package dev.laxa.mojimichi.platform

import kotlinx.coroutines.flow.StateFlow

/**
 * Platform services. Shared code depends only on these interfaces; Android implementations
 * live in androidMain, and every service has a harmless fallback so features degrade gracefully.
 */

interface SpeechService {
    /** False when no Japanese voice is installed. */
    val available: StateFlow<Boolean>

    /** Speaks kana. Callers must pass the dictionary reading, never kanji. */
    fun speak(kana: String)

    /** Opens the system screen for installing voice data. */
    fun installVoice()
}

data class InkPoint(val x: Float, val y: Float, val t: Long)

interface HandwritingRecognizer {
    val modelReady: StateFlow<Boolean>

    /** Downloads the Japanese model once (the only network use). Returns success. */
    suspend fun downloadModel(): Boolean

    /** Candidate characters/words for the drawn [strokes], best first. */
    suspend fun recognize(strokes: List<List<InkPoint>>, width: Float, height: Float): List<String>
}

interface ReminderScheduler {
    /** Shows a notification when reviews become due at [at] (null: nothing scheduled). */
    fun schedule(at: Long?)
    fun cancel()
}

/** Private storage for automatic backup snapshots, plus compression. */
interface BackupStorage {
    suspend fun listSnapshots(): List<String>
    suspend fun writeSnapshot(name: String, bytes: ByteArray)
    suspend fun readSnapshot(name: String): ByteArray?
    suspend fun deleteSnapshot(name: String)

    /** Writes into the folder the learner picked (a persisted document-tree permission). */
    suspend fun writeToFolder(folderUri: String, name: String, bytes: ByteArray): Boolean
    suspend fun listFolder(folderUri: String): List<String>
    suspend fun deleteFromFolder(folderUri: String, name: String)

    fun gzip(bytes: ByteArray): ByteArray
    fun gunzip(bytes: ByteArray): ByteArray

    val deviceName: String
    val appVersion: String
}

/** System file pickers, driven from the UI. */
interface DocumentPicker {
    fun createDocument(suggestedName: String, bytes: ByteArray, onDone: (Boolean) -> Unit)
    fun openDocument(onResult: (ByteArray?) -> Unit)
    fun pickFolder(onResult: (String?) -> Unit)
}

/** Asks for runtime permissions at the moment they become useful. */
interface Permissions {
    /** Review reminders: asked when onboarding finishes, not on first launch. */
    fun requestNotifications()
}

/** Opens links in the browser and shares text. */
interface Links {
    fun open(url: String)
    fun share(text: String)
}

/** Fallbacks used in tests and on platforms without the feature. */
object NoReminders : ReminderScheduler {
    override fun schedule(at: Long?) = Unit
    override fun cancel() = Unit
}

sealed interface InstallState {
    data object Checking : InstallState
    data class Installing(val progress: Float) : InstallState
    data object Ready : InstallState
    data class Failed(val message: String) : InstallState
}

/** Copies the bundled dictionary into app storage on first launch and after updates. */
interface DictionaryInstaller {
    val state: StateFlow<InstallState>
    suspend fun ensureInstalled()
}

/** Text sent to the app from elsewhere (the "Look up" text-selection menu, Share). */
class ExternalLookup {
    val pending = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    fun lookUp(text: String) {
        pending.value = text.trim().take(200)
    }
}

/**
 * Extension points for other editions of the app (such as a store build). This repository's
 * build uses [PlainEdition], which does nothing.
 */
interface Edition {
    /** A lesson or review session has just ended: a natural break in studying. */
    fun onStudyBreak()

    /** Extra rows at the end of Settings. */
    @androidx.compose.runtime.Composable
    fun SettingsExtras()
}

object PlainEdition : Edition {
    override fun onStudyBreak() = Unit

    @androidx.compose.runtime.Composable
    override fun SettingsExtras() = Unit
}

/** The open-source libraries in this build, as the JSON AboutLibraries generates at build time. */
fun interface LibraryList {
    fun json(): String?
}

/** Build facts the shared code needs. [issuesRepo] is the GitHub "owner/name" for reports, if any. */
data class AppInfo(val version: String, val issuesRepo: String?)

/** Live camera text reading for dictionary lookups (on-device OCR). */
interface CameraTextCapture {
    val supported: Boolean

    /**
     * The live camera, filling [modifier]. While [paused] is false, [onText] receives the Japanese
     * lines that overlap [aim] (the aiming box, as fractions of the preview) a few times a second.
     * Asks for the camera permission itself.
     */
    @androidx.compose.runtime.Composable
    fun Preview(aim: AimBox, paused: Boolean, onText: (List<String>) -> Unit, modifier: androidx.compose.ui.Modifier)
}

/** A rectangle as fractions (0..1) of the camera preview. */
data class AimBox(val left: Float, val top: Float, val right: Float, val bottom: Float)
