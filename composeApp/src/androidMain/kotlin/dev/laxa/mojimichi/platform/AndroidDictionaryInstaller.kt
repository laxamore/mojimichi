package dev.laxa.mojimichi.platform

import android.content.Context
import android.os.Build
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import dev.laxa.mojimichi.data.dict.DictDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * Copies assets/dict.db into the databases folder on first launch and whenever the app is
 * updated. The copy is streamed (the file is ~130 MB) and swapped in atomically.
 */
class AndroidDictionaryInstaller(private val context: Context) : DictionaryInstaller {
    private val _state = MutableStateFlow<InstallState>(InstallState.Checking)
    override val state: StateFlow<InstallState> = _state
    private val mutex = Mutex()

    private val dbFile: File get() = context.getDatabasePath(DB_NAME)
    private val marker: File get() = File(context.noBackupFilesDir, "dict.version")

    private val installKey: String by lazy {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
        "$code-${info.lastUpdateTime}"
    }

    override suspend fun ensureInstalled() = mutex.withLock {
        if (_state.value is InstallState.Ready) return@withLock
        withContext(Dispatchers.IO) {
            try {
                if (dbFile.exists() && marker.exists() && marker.readText() == installKey) {
                    _state.value = InstallState.Ready
                    return@withContext
                }
                _state.value = InstallState.Installing(0f)
                val expected = runCatching {
                    JSONObject(context.assets.open("$DB_NAME.json").bufferedReader().use { it.readText() }).getLong("size")
                }.getOrDefault(130_000_000L)
                dbFile.parentFile?.mkdirs()
                val tmp = File(dbFile.parentFile, "$DB_NAME.tmp")
                context.assets.open(DB_NAME).use { input ->
                    tmp.outputStream().use { output ->
                        val buffer = ByteArray(1 shl 16)
                        var copied = 0L
                        var lastReport = 0L
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            copied += n
                            if (copied - lastReport > 2_000_000) {
                                lastReport = copied
                                _state.value = InstallState.Installing((copied.toFloat() / expected).coerceAtMost(0.99f))
                            }
                        }
                    }
                }
                listOf("", "-journal", "-wal", "-shm").forEach { File(dbFile.path + it).delete() }
                check(tmp.renameTo(dbFile)) { "could not move dictionary into place" }
                marker.writeText(installKey)
                _state.value = InstallState.Ready
            } catch (e: Exception) {
                _state.value = InstallState.Failed(e.message ?: e::class.simpleName.orEmpty())
            }
        }
    }

    /** Opens the installed dictionary. Only call once [state] is [InstallState.Ready]. */
    fun openDriver(): SqlDriver = AndroidSqliteDriver(DictDatabase.Schema, context, DB_NAME)

    companion object {
        const val DB_NAME = "dict.db"
    }
}
