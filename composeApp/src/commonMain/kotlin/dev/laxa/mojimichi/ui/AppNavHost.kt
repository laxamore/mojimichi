package dev.laxa.mojimichi.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import dev.laxa.mojimichi.core.model.ItemKey
import dev.laxa.mojimichi.ui.navigation.AboutRoute
import dev.laxa.mojimichi.ui.navigation.LibrariesRoute
import dev.laxa.mojimichi.ui.navigation.BackupRoute
import dev.laxa.mojimichi.ui.navigation.ComponentRoute
import dev.laxa.mojimichi.ui.navigation.DictionaryRoute
import dev.laxa.mojimichi.ui.navigation.ExamRoute
import dev.laxa.mojimichi.ui.navigation.HomeRoute
import dev.laxa.mojimichi.ui.navigation.ItemCheckRoute
import dev.laxa.mojimichi.ui.navigation.KanjiRoute
import dev.laxa.mojimichi.ui.navigation.LeechesRoute
import dev.laxa.mojimichi.ui.navigation.LessonsRoute
import dev.laxa.mojimichi.ui.navigation.LevelRoute
import dev.laxa.mojimichi.ui.navigation.ListDetailRoute
import dev.laxa.mojimichi.ui.navigation.ListsRoute
import dev.laxa.mojimichi.ui.navigation.PlacementRoute
import dev.laxa.mojimichi.ui.navigation.Practice
import dev.laxa.mojimichi.ui.navigation.ReviewsRoute
import dev.laxa.mojimichi.ui.navigation.SettingsRoute
import dev.laxa.mojimichi.ui.navigation.StatsRoute
import dev.laxa.mojimichi.ui.navigation.StudyRoute
import dev.laxa.mojimichi.ui.navigation.WordRoute
import dev.laxa.mojimichi.ui.navigation.WritingRoute
import dev.laxa.mojimichi.ui.screens.dictionary.ComponentScreen
import dev.laxa.mojimichi.ui.screens.dictionary.DictionaryScreen
import dev.laxa.mojimichi.ui.screens.dictionary.KanjiScreen
import dev.laxa.mojimichi.ui.screens.dictionary.WordScreen
import dev.laxa.mojimichi.ui.screens.home.HomeScreen
import dev.laxa.mojimichi.ui.screens.lists.ListDetailScreen
import dev.laxa.mojimichi.ui.screens.lists.ListsScreen
import dev.laxa.mojimichi.ui.screens.settings.AboutScreen
import dev.laxa.mojimichi.ui.screens.settings.LibrariesScreen
import dev.laxa.mojimichi.ui.screens.settings.BackupScreen
import dev.laxa.mojimichi.ui.screens.settings.SettingsScreen
import dev.laxa.mojimichi.ui.screens.study.ExamScreen
import dev.laxa.mojimichi.ui.screens.study.ItemCheckScreen
import dev.laxa.mojimichi.ui.screens.study.LeechesScreen
import dev.laxa.mojimichi.ui.screens.study.LessonScreen
import dev.laxa.mojimichi.ui.screens.study.LevelScreen
import dev.laxa.mojimichi.ui.screens.study.PlacementScreen
import dev.laxa.mojimichi.ui.screens.study.ReviewArgs
import dev.laxa.mojimichi.ui.screens.study.ReviewScreen
import dev.laxa.mojimichi.ui.screens.study.StatsScreen
import dev.laxa.mojimichi.ui.screens.study.StudyScreen
import dev.laxa.mojimichi.ui.screens.study.WritingArgs
import dev.laxa.mojimichi.ui.screens.study.WritingScreen

@Composable
fun AppNavHost(nav: NavHostController, modifier: Modifier = Modifier) {
    val back: () -> Unit = { nav.popBackStack() }
    val open: (ItemKey) -> Unit = { nav.openItem(it) }
    val check: (ItemKey) -> Unit = { nav.navigate(ItemCheckRoute(it.raw)) }

    NavHost(nav, startDestination = HomeRoute, modifier = modifier) {
        composable<HomeRoute> {
            HomeScreen(
                onLessons = { nav.navigate(LessonsRoute) },
                onReviews = { nav.navigate(ReviewsRoute()) },
                onWritingLessons = { nav.navigate(WritingRoute("lessons")) },
                onWritingReviews = { nav.navigate(WritingRoute("reviews")) },
                onPlacement = { nav.navigate(PlacementRoute) },
                onStats = { nav.navigate(StatsRoute) },
                onLevel = { nav.navigate(LevelRoute(it)) },
                onBackup = { nav.navigate(BackupRoute) },
                onLeeches = { nav.navigate(LeechesRoute) },
            )
        }
        composable<StudyRoute> {
            StudyScreen(
                onLevel = { nav.navigate(LevelRoute(it)) },
                onPlacement = { nav.navigate(PlacementRoute) },
                onPractice = { nav.navigate(ReviewsRoute(practice = it)) },
                onLeeches = { nav.navigate(LeechesRoute) },
                onWritingLessons = { nav.navigate(WritingRoute("lessons")) },
            )
        }
        composable<DictionaryRoute> { DictionaryScreen(onOpen = open) }
        composable<ListsRoute> { ListsScreen(onOpen = { nav.navigate(ListDetailRoute(it)) }) }
        composable<SettingsRoute> { SettingsScreen(onBackup = { nav.navigate(BackupRoute) }, onAbout = { nav.navigate(AboutRoute) }) }

        composable<LessonsRoute> { LessonScreen(onBack = back, onOpen = open) }
        composable<ReviewsRoute> { entry ->
            val r = entry.toRoute<ReviewsRoute>()
            ReviewScreen(ReviewArgs(r.practice, r.listId, r.level), onBack = back, onOpen = open)
        }
        composable<WritingRoute> { entry ->
            val r = entry.toRoute<WritingRoute>()
            WritingScreen(WritingArgs(r.mode, r.literal), onBack = back)
        }
        composable<ExamRoute> { entry -> ExamScreen(entry.toRoute<ExamRoute>().level, onBack = back, onOpen = open) }
        composable<PlacementRoute> {
            PlacementScreen(onBack = back, onExam = { level ->
                nav.popBackStack()
                nav.navigate(ExamRoute(level))
            })
        }
        composable<ItemCheckRoute> { entry -> ItemCheckScreen(ItemKey(entry.toRoute<ItemCheckRoute>().key), onBack = back) }

        composable<KanjiRoute> { entry ->
            KanjiScreen(
                entry.toRoute<KanjiRoute>().literal,
                onBack = back,
                onOpen = open,
                onPractice = { nav.navigate(WritingRoute("practice", it)) },
                onCheck = check,
            )
        }
        composable<WordRoute> { entry ->
            val r = entry.toRoute<WordRoute>()
            WordScreen(r.entSeq, r.form, onBack = back, onOpen = open, onCheck = check)
        }
        composable<ComponentRoute> { entry -> ComponentScreen(entry.toRoute<ComponentRoute>().id, onBack = back, onOpen = open, onCheck = check) }
        composable<LevelRoute> { entry ->
            LevelScreen(
                entry.toRoute<LevelRoute>().level,
                onBack = back,
                onOpen = open,
                onExam = { nav.navigate(ExamRoute(it)) },
                onPractice = { nav.navigate(ReviewsRoute(practice = Practice.LEVEL, level = it)) },
            )
        }
        composable<ListDetailRoute> { entry ->
            ListDetailScreen(
                entry.toRoute<ListDetailRoute>().id,
                onBack = back,
                onOpen = open,
                onPractice = { nav.navigate(ReviewsRoute(practice = Practice.LIST, listId = it)) },
            )
        }
        composable<BackupRoute> { BackupScreen(onBack = back) }
        composable<AboutRoute> { AboutScreen(onBack = back, onLibraries = { nav.navigate(LibrariesRoute) }) }
        composable<LibrariesRoute> { LibrariesScreen(onBack = back) }
        composable<StatsRoute> { StatsScreen(onBack = back, onOpen = open) }
        composable<LeechesRoute> { LeechesScreen(onBack = back, onOpen = open, onPractice = { nav.navigate(ReviewsRoute(practice = Practice.LEECHES)) }) }
    }
}
