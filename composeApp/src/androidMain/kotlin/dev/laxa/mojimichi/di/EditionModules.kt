package dev.laxa.mojimichi.di

import org.koin.core.module.Module

/**
 * Modules another edition of the app loads on top of [androidModule], overriding its bindings
 * (for example a different [dev.laxa.mojimichi.platform.Edition]). Empty in this repository.
 */
val editionModules: List<Module> = emptyList()
