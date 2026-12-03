package dev.laxa.mojimichi.di

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import dev.laxa.mojimichi.BuildConfig
import dev.laxa.mojimichi.R
import dev.laxa.mojimichi.core.model.Lang
import dev.laxa.mojimichi.data.user.AppSettings
import dev.laxa.mojimichi.data.user.UserDatabase
import dev.laxa.mojimichi.platform.ActivityDocumentPicker
import dev.laxa.mojimichi.platform.ActivityPermissions
import dev.laxa.mojimichi.platform.AndroidBackupStorage
import dev.laxa.mojimichi.platform.AndroidCameraCapture
import dev.laxa.mojimichi.platform.AndroidDictionaryInstaller
import dev.laxa.mojimichi.platform.AndroidLinks
import dev.laxa.mojimichi.platform.AndroidSpeech
import dev.laxa.mojimichi.platform.AppInfo
import dev.laxa.mojimichi.platform.BackupStorage
import dev.laxa.mojimichi.platform.CameraTextCapture
import dev.laxa.mojimichi.platform.DictionaryInstaller
import dev.laxa.mojimichi.platform.DocumentPicker
import dev.laxa.mojimichi.platform.Edition
import dev.laxa.mojimichi.platform.HandwritingRecognizer
import dev.laxa.mojimichi.platform.LibraryList
import dev.laxa.mojimichi.platform.Links
import dev.laxa.mojimichi.platform.MlKitHandwriting
import dev.laxa.mojimichi.platform.Permissions
import dev.laxa.mojimichi.platform.PlainEdition
import dev.laxa.mojimichi.platform.ReminderScheduler
import dev.laxa.mojimichi.platform.SpeechService
import dev.laxa.mojimichi.platform.WorkReminders
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.bind
import org.koin.dsl.module
import java.util.Locale

val androidModule = module {
    single { AndroidDictionaryInstaller(androidContext()) } bind DictionaryInstaller::class
    single<SqlDriver>(DICT_DRIVER) { get<AndroidDictionaryInstaller>().openDriver() }
    single<SqlDriver>(USER_DRIVER) { AndroidSqliteDriver(UserDatabase.Schema, androidContext(), "user.db") }
    single(DEFAULT_SETTINGS) {
        // A phone in Japanese gets the Japanese interface with English meanings.
        when (Locale.getDefault().language) {
            "in", "id" -> AppSettings(appLang = Lang.Indonesian, meaningLang = Lang.Indonesian)
            "ja" -> AppSettings(appLang = Lang.Japanese, meaningLang = Lang.English)
            else -> AppSettings(appLang = Lang.English, meaningLang = Lang.English)
        }
    }
    single<SpeechService> { AndroidSpeech(androidContext()) }
    single<HandwritingRecognizer> { MlKitHandwriting() }
    single<ReminderScheduler> { WorkReminders(androidContext()) }
    single<BackupStorage> { AndroidBackupStorage(androidContext()) }
    single { ActivityDocumentPicker(androidContext()) } bind DocumentPicker::class
    single<Links> { AndroidLinks(androidContext()) }
    single { ActivityPermissions() } bind Permissions::class
    single<CameraTextCapture> { AndroidCameraCapture() }
    single { AppInfo(BuildConfig.VERSION_NAME, BuildConfig.ISSUES_REPO.ifBlank { null }) }
    single<Edition> { PlainEdition }
    single {
        LibraryList {
            runCatching { androidContext().resources.openRawResource(R.raw.aboutlibraries).bufferedReader().use { it.readText() } }.getOrNull()
        }
    }
}
