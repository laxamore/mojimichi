package dev.laxa.mojimichi.platform

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.documentfile.provider.DocumentFile
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.MlKitException
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.vision.digitalink.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.DigitalInkRecognizer
import com.google.mlkit.vision.digitalink.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.Ink
import com.google.mlkit.vision.digitalink.RecognitionContext
import com.google.mlkit.vision.digitalink.WritingArea
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Awaits a Play services task without the extra coroutines artifact. */
suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { cont.resume(it) }
    addOnFailureListener { cont.resumeWithException(it) }
    addOnCanceledListener { cont.cancel() }
}

// ====================================================================== speech

class AndroidSpeech(private val context: Context) : SpeechService {
    private val _available = MutableStateFlow(false)
    override val available: StateFlow<Boolean> = _available
    private var tts: TextToSpeech? = null

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val result = tts?.setLanguage(Locale.JAPANESE) ?: TextToSpeech.LANG_NOT_SUPPORTED
                _available.value = result >= TextToSpeech.LANG_AVAILABLE
            }
        }
    }

    override fun speak(kana: String) {
        if (kana.isBlank()) return
        tts?.speak(kana, TextToSpeech.QUEUE_FLUSH, null, "mojimichi-${kana.hashCode()}")
    }

    override fun installVoice() {
        context.startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

// ====================================================================== handwriting

class MlKitHandwriting : HandwritingRecognizer {
    private val model = DigitalInkRecognitionModel.builder(DigitalInkRecognitionModelIdentifier.fromLanguageTag("ja")!!).build()
    private val manager = RemoteModelManager.getInstance()
    private val _ready = MutableStateFlow(false)
    override val modelReady: StateFlow<Boolean> = _ready
    private var recognizer: DigitalInkRecognizer? = null

    init {
        manager.isModelDownloaded(model).addOnSuccessListener { _ready.value = it }
    }

    override suspend fun downloadModel(): Boolean = try {
        manager.download(model, DownloadConditions.Builder().build()).awaitResult()
        _ready.value = true
        true
    } catch (e: MlKitException) {
        false
    }

    override suspend fun recognize(strokes: List<List<InkPoint>>, width: Float, height: Float): List<String> {
        if (!_ready.value || strokes.isEmpty()) return emptyList()
        val client = recognizer ?: DigitalInkRecognition.getClient(DigitalInkRecognizerOptions.builder(model).build()).also { recognizer = it }
        val ink = Ink.builder().apply {
            strokes.filter { it.isNotEmpty() }.forEach { s ->
                addStroke(Ink.Stroke.builder().apply { s.forEach { p -> addPoint(Ink.Point.create(p.x, p.y, p.t)) } }.build())
            }
        }.build()
        return try {
            val context = RecognitionContext.builder().setPreContext("").setWritingArea(WritingArea(width, height)).build()
            client.recognize(ink, context).awaitResult().candidates.map { it.text }
        } catch (e: Exception) {
            emptyList()
        }
    }
}

// ====================================================================== backup files

class AndroidBackupStorage(private val context: Context) : BackupStorage {
    private val dir: File get() = File(context.filesDir, "snapshots").apply { mkdirs() }

    override suspend fun listSnapshots(): List<String> = withContext(Dispatchers.IO) { dir.list()?.toList().orEmpty() }
    override suspend fun writeSnapshot(name: String, bytes: ByteArray) = withContext(Dispatchers.IO) { File(dir, name).writeBytes(bytes) }
    override suspend fun readSnapshot(name: String): ByteArray? = withContext(Dispatchers.IO) { File(dir, name).takeIf { it.exists() }?.readBytes() }
    override suspend fun deleteSnapshot(name: String) {
        withContext(Dispatchers.IO) { File(dir, name).delete() }
    }

    override suspend fun writeToFolder(folderUri: String, name: String, bytes: ByteArray): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val folder = DocumentFile.fromTreeUri(context, Uri.parse(folderUri)) ?: return@runCatching false
            val file = folder.createFile("application/octet-stream", name) ?: return@runCatching false
            context.contentResolver.openOutputStream(file.uri)?.use { it.write(bytes) } ?: return@runCatching false
            true
        }.getOrDefault(false)
    }

    override suspend fun listFolder(folderUri: String): List<String> = withContext(Dispatchers.IO) {
        runCatching { DocumentFile.fromTreeUri(context, Uri.parse(folderUri))?.listFiles()?.mapNotNull { it.name } }.getOrNull().orEmpty()
    }

    override suspend fun deleteFromFolder(folderUri: String, name: String) {
        withContext(Dispatchers.IO) {
            runCatching { DocumentFile.fromTreeUri(context, Uri.parse(folderUri))?.findFile(name)?.delete() }
        }
    }

    override fun gzip(bytes: ByteArray): ByteArray = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(bytes) } }.toByteArray()
    override fun gunzip(bytes: ByteArray): ByteArray = GZIPInputStream(bytes.inputStream()).use { it.readBytes() }

    override val deviceName: String = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
    override val appVersion: String = runCatching {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull() ?: "?"
}

// ====================================================================== system file pickers

/**
 * Bridges [DocumentPicker] to activity-result launchers. [attach] must be called from the
 * activity's onCreate, before it starts.
 */
class ActivityDocumentPicker(private val context: Context) : DocumentPicker {
    private var create: ActivityResultLauncher<String>? = null
    private var open: ActivityResultLauncher<Array<String>>? = null
    private var folder: ActivityResultLauncher<Uri?>? = null
    private var pendingBytes: ByteArray? = null
    private var onCreated: ((Boolean) -> Unit)? = null
    private var onOpened: ((ByteArray?) -> Unit)? = null
    private var onFolder: ((String?) -> Unit)? = null

    fun attach(activity: ComponentActivity) {
        create = activity.registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
            val ok = uri != null && runCatching {
                activity.contentResolver.openOutputStream(uri)?.use { it.write(pendingBytes) } != null
            }.getOrDefault(false)
            pendingBytes = null
            onCreated?.invoke(ok)
        }
        open = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            onOpened?.invoke(uri?.let { u -> runCatching { activity.contentResolver.openInputStream(u)?.use { it.readBytes() } }.getOrNull() })
        }
        folder = activity.registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
            }
            onFolder?.invoke(uri?.toString())
        }
    }

    override fun createDocument(suggestedName: String, bytes: ByteArray, onDone: (Boolean) -> Unit) {
        pendingBytes = bytes
        onCreated = onDone
        create?.launch(suggestedName) ?: onDone(false)
    }

    override fun openDocument(onResult: (ByteArray?) -> Unit) {
        onOpened = onResult
        open?.launch(arrayOf("*/*")) ?: onResult(null)
    }

    override fun pickFolder(onResult: (String?) -> Unit) {
        onFolder = onResult
        folder?.launch(null) ?: onResult(null)
    }
}

/** Forwards permission requests to the running activity (requests need an activity). */
class ActivityPermissions : Permissions {
    var activity: Permissions? = null
    override fun requestNotifications() {
        activity?.requestNotifications()
    }
}

class AndroidLinks(private val context: Context) : Links {
    override fun open(url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    override fun share(text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
