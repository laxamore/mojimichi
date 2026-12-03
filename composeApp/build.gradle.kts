import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.sqldelight)
    alias(libs.plugins.aboutLibraries)
}

kotlin {
    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    // iOS targets are added on macOS when the iOS app is set up (see README, "iOS").

    sourceSets {
        all {
            languageSettings.optIn("kotlin.time.ExperimentalTime")
        }
        commonMain.dependencies {
            implementation(libs.aboutlibraries.compose.m3)
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.materialIconsExtended)
            implementation(compose.ui)
            implementation(libs.lifecycle.viewmodel.compose)
            implementation(libs.lifecycle.runtime.compose)
            implementation(libs.navigation.compose)
            implementation(libs.koin.core)
            implementation(libs.koin.compose)
            implementation(libs.koin.compose.viewmodel)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.datetime)
            implementation(libs.sqldelight.runtime)
            implementation(libs.sqldelight.coroutines)
        }
        androidMain.dependencies {
            implementation(libs.androidx.activity.compose)
            implementation(libs.androidx.core.ktx)
            implementation(libs.androidx.work.runtime)
            implementation(libs.androidx.glance.appwidget)
            implementation(libs.androidx.glance.material3)
            implementation(libs.androidx.camera.camera2)
            implementation(libs.androidx.camera.lifecycle)
            implementation(libs.androidx.camera.view)
            implementation(libs.androidx.documentfile)
            implementation(libs.kotlinx.coroutines.android)
            implementation(libs.koin.android)
            implementation(libs.sqldelight.android.driver)
            implementation(libs.mlkit.digital.ink)
            implementation(libs.mlkit.text.japanese)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }
        androidUnitTest.dependencies {
            implementation(libs.sqldelight.sqlite.driver)
        }
    }
}

android {
    namespace = "dev.laxa.mojimichi"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "dev.laxa.mojimichi"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 1
        versionName = "1.0.0"
        buildConfigField("String", "ISSUES_REPO", "\"${providers.gradleProperty("mojimichi.issuesRepo").getOrElse("").trim()}\"")
    }

    buildFeatures {
        buildConfig = true
    }

    signingConfigs {
        // Release builds are signed with a key described in keystore.properties when present
        // (see README, "Release signing"); otherwise the debug key is used so the APK installs.
        val props = rootProject.file("keystore.properties")
        if (props.exists()) {
            val p = Properties().apply { props.inputStream().use { load(it) } }
            create("release") {
                storeFile = rootProject.file(p.getProperty("storeFile"))
                storePassword = p.getProperty("storePassword")
                keyAlias = p.getProperty("keyAlias")
                keyPassword = p.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
        getByName("debug") {
            applicationIdSuffix = ".debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        // ML Kit's native libraries are large; compressing them roughly halves their download size.
        jniLibs.useLegacyPackaging = true
    }

    // One APK per CPU architecture: ML Kit ships ~20 MB of native code per architecture.
    // Phones use arm64-v8a (or armeabi-v7a on old devices); x86_64 is for emulators.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = false
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

// The dictionary database is generated (tools/dictbuilder) rather than committed; fail early
// with instructions instead of producing an app without a dictionary.
val checkDictionary by tasks.registering {
    val db = file("src/androidMain/assets/dict.db")
    doLast {
        if (!db.exists()) {
            throw GradleException(
                "Missing ${db.path}. Build it first:\n  cd tools/dictbuilder && python3 -m dictbuilder fetch && python3 -m dictbuilder build",
            )
        }
    }
}
tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(checkDictionary) }

sqldelight {
    databases {
        create("DictDatabase") {
            packageName.set("dev.laxa.mojimichi.data.dict")
            srcDirs.setFrom("src/commonMain/sqldelight/dict")
            dialect("app.cash.sqldelight:sqlite-3-18-dialect:${libs.versions.sqldelight.get()}")
        }
        create("UserDatabase") {
            packageName.set("dev.laxa.mojimichi.data.user")
            srcDirs.setFrom("src/commonMain/sqldelight/user")
            dialect("app.cash.sqldelight:sqlite-3-18-dialect:${libs.versions.sqldelight.get()}")
            schemaOutputDirectory.set(file("src/commonMain/sqldelight/user/schemas"))
            verifyMigrations.set(true)
        }
    }
}

// The library list is quick to build but can be wrongly considered up to date after the
// dependencies change, leaving libraries out of the licenses screen; always rebuild it.
tasks.matching { it.name.startsWith("prepareLibraryDefinitions") }.configureEach {
    outputs.upToDateWhen { false }
}

// Another edition of the app (see di/EditionModules.kt) can add its own build setup here.
if (file("edition.gradle.kts").exists()) apply(from = "edition.gradle.kts")
