package dev.laxa.mojimichi.di

import dev.laxa.mojimichi.data.backup.BackupManager
import dev.laxa.mojimichi.data.dict.DictionaryRepository
import dev.laxa.mojimichi.data.user.AppSettings
import dev.laxa.mojimichi.data.user.SettingsRepository
import dev.laxa.mojimichi.data.user.StudyRepository
import dev.laxa.mojimichi.data.user.UserDatabase
import dev.laxa.mojimichi.platform.DictionaryInstaller
import dev.laxa.mojimichi.platform.ExternalLookup
import dev.laxa.mojimichi.platform.InstallState
import dev.laxa.mojimichi.study.AppClock
import dev.laxa.mojimichi.study.StudyItemFactory
import dev.laxa.mojimichi.study.StudyService
import dev.laxa.mojimichi.study.SystemClock
import dev.laxa.mojimichi.ui.screens.dictionary.ComponentViewModel
import dev.laxa.mojimichi.ui.screens.dictionary.DictionaryViewModel
import dev.laxa.mojimichi.ui.screens.dictionary.KanjiViewModel
import dev.laxa.mojimichi.ui.screens.dictionary.WordViewModel
import dev.laxa.mojimichi.ui.screens.home.HomeViewModel
import dev.laxa.mojimichi.ui.screens.lists.ListDetailViewModel
import dev.laxa.mojimichi.ui.screens.lists.ListsViewModel
import dev.laxa.mojimichi.ui.screens.settings.AboutViewModel
import dev.laxa.mojimichi.ui.screens.settings.BackupViewModel
import dev.laxa.mojimichi.ui.screens.settings.SettingsViewModel
import dev.laxa.mojimichi.ui.screens.study.ExamViewModel
import dev.laxa.mojimichi.ui.screens.study.ItemCheckViewModel
import dev.laxa.mojimichi.ui.screens.study.LeechesViewModel
import dev.laxa.mojimichi.ui.screens.study.LessonViewModel
import dev.laxa.mojimichi.ui.screens.study.LevelViewModel
import dev.laxa.mojimichi.ui.screens.study.PlacementViewModel
import dev.laxa.mojimichi.ui.screens.study.ReviewArgs
import dev.laxa.mojimichi.ui.screens.study.ReviewViewModel
import dev.laxa.mojimichi.ui.screens.study.StatsViewModel
import dev.laxa.mojimichi.ui.screens.study.StudyViewModel
import dev.laxa.mojimichi.ui.screens.study.WritingArgs
import dev.laxa.mojimichi.ui.screens.study.WritingViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.core.qualifier.named
import org.koin.dsl.module

val DICT_DRIVER = named("dict")
val USER_DRIVER = named("user")
val DEFAULT_SETTINGS = named("defaultSettings")

/** Shared dependencies. Platform modules provide the drivers, [DEFAULT_SETTINGS] and platform services. */
val commonModule = module {
    single<AppClock> { SystemClock() }
    single { ExternalLookup() }
    single { DictionaryRepository(get(DICT_DRIVER), Dispatchers.IO) }
    single { UserDatabase(get(USER_DRIVER)) }
    single { StudyRepository(get(), Dispatchers.IO) }
    single { SettingsRepository(get(), Dispatchers.IO, get<AppSettings>(DEFAULT_SETTINGS)) }
    single { StudyItemFactory(get(), get()) }
    single { StudyService(get(), get(), get(), get(), get()) }
    single {
        val scope = this
        BackupManager(
            db = get(), study = get(), settings = get(), storage = get(), clock = get(),
            dictVersion = {
                if (scope.get<DictionaryInstaller>().state.value is InstallState.Ready) {
                    scope.get<DictionaryRepository>().meta("data_version")
                } else {
                    null
                }
            },
            io = Dispatchers.IO,
        )
    }

    viewModelOf(::HomeViewModel)
    viewModelOf(::StudyViewModel)
    viewModelOf(::LessonViewModel)
    viewModel { (args: ReviewArgs) -> ReviewViewModel(args, get(), get(), get(), get(), get()) }
    viewModel { (level: Int) -> ExamViewModel(level, get(), get(), get(), get(), get()) }
    viewModelOf(::PlacementViewModel)
    viewModel { (key: dev.laxa.mojimichi.core.model.ItemKey) -> ItemCheckViewModel(key, get(), get(), get(), get()) }
    viewModel { (args: WritingArgs) -> WritingViewModel(args, get(), get(), get(), get(), get()) }
    viewModel { (level: Int) -> LevelViewModel(level, get(), get(), get()) }
    viewModelOf(::LeechesViewModel)
    viewModelOf(::StatsViewModel)
    viewModelOf(::DictionaryViewModel)
    viewModel { (literal: String) -> KanjiViewModel(literal, get(), get(), get(), get(), get()) }
    viewModel { (entSeq: Long, form: String) -> WordViewModel(entSeq, form, get(), get(), get(), get(), get()) }
    viewModel { (id: String) -> ComponentViewModel(id, get(), get(), get(), get(), get()) }
    viewModelOf(::ListsViewModel)
    viewModel { (id: Long) -> ListDetailViewModel(id, get()) }
    viewModelOf(::SettingsViewModel)
    viewModelOf(::BackupViewModel)
    viewModelOf(::AboutViewModel)
}
