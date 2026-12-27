@file:Suppress("UnstableApiUsage")

import com.android.build.gradle.tasks.PackageAndroidArtifact
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.util.removeSuffixIfPresent
import java.util.Base64
import java.util.Properties

val aboutLibsVersion = "13.1.0" // keep in sync with plugin version
val kotlinVersion = "2.3.0"

plugins {
    id("com.android.application")
    id("com.android.built-in-kotlin")
    id("androidx.baselineprofile")
    kotlin("plugin.parcelize")
    kotlin("plugin.compose")
    id("com.mikepenz.aboutlibraries.plugin")
    id("com.mikepenz.aboutlibraries.plugin.android")
}

android {
    val packageProperties = readProperties(file("../package.properties"))
    fun resolveProperties(property: String): String? {
        return if (project.hasProperty(property)) project.properties[property].toString()
        else packageProperties.getOrDefault(property, null) as String?
    }

    val releaseType = resolveProperties("releaseType")!!
    val appIdOverride = resolveProperties("appIdOverride")
    val vnos = resolveProperties("version" + "NameSuffixOverride")

    val myVersionName = "." + (vnos ?: "git rev-parse --short=7 HEAD".runCommand(workingDir = rootDir))
    if (releaseType.contains("\"")) {
        throw IllegalArgumentException("releaseType must not contain \"")
    }

    namespace = "org.akanework.gramophone"
    compileSdk = 37

    signingConfigs {
        create("release") {
            if (resolveProperties("AKANE_RELEASE_KEY_ALIAS") != null) {
                storeFile = file(resolveProperties("AKANE_RELEASE_STORE_FILE")!!)
                storePassword = resolveProperties("AKANE_RELEASE_STORE_PASSWORD")
                keyAlias = resolveProperties("AKANE_RELEASE_KEY_ALIAS")
                keyPassword = resolveProperties("AKANE_RELEASE_KEY_PASSWORD")
            }
        }
        create("release2") {
            if (resolveProperties("AKANE2_RELEASE_KEY_ALIAS")!= null) {
                storeFile = file(resolveProperties("AKANE2_RELEASE_STORE_FILE")!!)
                storePassword = resolveProperties("AKANE2_RELEASE_STORE_PASSWORD")
                keyAlias = resolveProperties("AKANE2_RELEASE_KEY_ALIAS")
                keyPassword = resolveProperties("AKANE2_RELEASE_KEY_PASSWORD")
            }
        }
        // Mod: fixed signing key for the personal mod build so CI artifacts can
        // be installed over the previous version. The keystore is stored as
        // base64 text (snapshot pushes cannot carry binary files) and decoded
        // by the decodeModKeystore task below (no configuration-time IO, which
        // configuration cache rejects). This repository is private; do not
        // reuse this key for anything public.
        create("mod") {
            storeFile = File(projectDir, "build/mod-signing.keystore")
            storeType = "PKCS12"
            storePassword = "gramophone-mod"
            keyAlias = "gramophone-mod"
            keyPassword = "gramophone-mod"
        }
    }

    androidResources {
        generateLocaleConfig = true
    }

    buildFeatures {
        buildConfig = true
        prefab = true
        compose = true
    }

    packaging {
        dex {
            useLegacyPackaging = false
        }
        jniLibs {
            useLegacyPackaging = false
            // https://issuetracker.google.com/issues/168777344#comment11
            pickFirsts += "lib/arm64-v8a/libdlfunc.so"
            pickFirsts += "lib/armeabi-v7a/libdlfunc.so"
            pickFirsts += "lib/x86/libdlfunc.so"
            pickFirsts += "lib/x86_64/libdlfunc.so"
        }
        resources {
            // https://youtrack.jetbrains.com/issue/KT-48019/Bundle-Kotlin-Tooling-Metadata-into-apk-artifacts
            excludes += "kotlin-tooling-metadata.json"
            // https://issuetracker.google.com/issues/152898926#comment7
            excludes += "META-INF/*.version"
            // https://github.com/Kotlin/kotlinx.coroutines?tab=readme-ov-file#avoiding-including-the-debug-infrastructure-in-the-resulting-apk
            excludes += "DebugProbesKt.bin"
            // covered by AboutLicenses instead
            excludes += "META-INF/androidx/*/*/LICENSE.txt"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    lint {
        lintConfig = file("lint.xml")
    }

    defaultConfig {
        applicationId = appIdOverride ?: "org.akanework.gramophone"
        minSdk = 23
        targetSdk = 37
        versionCode = 24
        versionName = "1.1.2"
        if (releaseType != "Release" || vnos != null) {
            // by default the git commit hash is appended for non-release builds, however overrides
            // will apply unconditionally
            versionNameSuffix = vnos ?: myVersionName
        }
        buildConfigField(
            "String",
            "MY_VERSION_NAME",
            "\"$versionName$myVersionName\""
        )
        buildConfigField(
            "String",
            "RELEASE_TYPE",
            "\"$releaseType\""
        )
        buildConfigField(
            "boolean",
            "DISABLE_MEDIA_STORE_FILTER",
            "false"
        )
        buildConfigField(
            "boolean",
            "IS_GOOGLEPLAY",
            "false"
        )
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.getByName("release")
        }
        create("googlePlayRelease") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.getByName("release2")
            buildConfigField(
                "boolean",
                "IS_GOOGLEPLAY",
                "true"
            )
            buildConfigField(
                "String",
                "RELEASE_TYPE",
                "\"$releaseType-play\""
            )
            matchingFallbacks += "release"
        }
        create("benchmarkRelease") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            buildConfigField(
                "boolean",
                "DISABLE_MEDIA_STORE_FILTER",
                "true"
            )
            signingConfig = signingConfigs.getByName("release")
            matchingFallbacks += "release"
        }
        create("nonMinifiedRelease") {
            isMinifyEnabled = false
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            buildConfigField(
                "boolean",
                "DISABLE_MEDIA_STORE_FILTER",
                "true"
            )
            signingConfig = signingConfigs.getByName("release")
            matchingFallbacks += "release"
        }
        create("profiling") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            isProfileable = true
            signingConfig = signingConfigs.getByName("release")
            matchingFallbacks += "release"
        }
        create("userdebug") {
            isMinifyEnabled = false
            isProfileable = true
            isJniDebuggable = true
            isPseudoLocalesEnabled = true
            signingConfig = signingConfigs.getByName("release")
            matchingFallbacks += "release"
        }
        debug {
            // Mod: release-ified debug build. Keep the .debug suffix (coexist with
            // upstream, in-place updates) and the Santa-hat icon from src/debug,
            // but ship R8-optimized like release and without LeakCanary heap dumps.
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            isPseudoLocalesEnabled = true
            applicationIdSuffix = ".debug"
            signingConfig = signingConfigs.getByName("mod")
        }
        forEach {
            it.vcsInfo {
                include = false
            }
            if (project.hasProperty("AKANE_RELEASE_KEY_ALIAS") || project.hasProperty("signing2")) {
                it.signingConfig = signingConfigs[if (project.hasProperty("signing2"))
                    "release2" else "release"]
            }
            it.isCrunchPngs = false // for reproducible builds TODO how much size impact does this have? where are the pngs from? can we use webp?
        }
    }

    sourceSets {
        getByName("debug") {
            // This does NOT remove src/debug/ source sets, hence "debug" is a superset of "userdebug"
            // TODO it seems this broke and that caused Reflections to crash
            java.directories += "src/userdebug/java"
            kotlin.directories += "src/userdebug/kotlin"
            resources.directories += "src/userdebug/resources"
            res.directories += "src/userdebug/res"
            assets.directories += "src/userdebug/assets"
            aidl.directories += "src/userdebug/aidl"
            renderscript.directories += "src/userdebug/renderscript"
            baselineProfiles.directories += "src/userdebug/baselineProfiles"
            jniLibs.directories += "src/userdebug/jniLibs"
            shaders.directories += "src/userdebug/shaders"
            mlModels.directories += "src/userdebug/mlModels"
        }
    }

    // https://gitlab.com/IzzyOnDroid/repo/-/issues/491
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    testOptions.unitTests.isIncludeAndroidResources = true
}



kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_21
        freeCompilerArgs = listOf(
            "-Xno-param-assertions",
            "-Xno-call-assertions",
            "-Xno-receiver-assertions",
            "-Xannotation-default-target=param-property", // can remove later
        )
    }
}

base {
    archivesName = "Gramophone-${android.defaultConfig.versionName}${android.defaultConfig.versionNameSuffix ?: ""}"
}

baselineProfile {
    dexLayoutOptimization = true
}

// https://stackoverflow.com/a/77745844
tasks.withType<PackageAndroidArtifact> {
    doFirst { appMetadata.asFile.orNull?.writeText("") }
}

aboutLibraries {
    offlineMode = true
    collect {
        configPath = file("config")
        filterVariants.add("release")
    }
    library {
        requireLicense = true
    }
    export {
        // Remove the "generated" timestamp to allow for reproducible builds
        excludeFields = listOf("generated")
    }
    license {
        strictMode = com.mikepenz.aboutlibraries.plugin.StrictMode.FAIL
        allowedLicenses.addAll("Apache-2.0", "MIT", "BSD-2-Clause", "BSD-3-Clause", "LGPL-2.1-or-later")
    }
}

dependencies {
    implementation(project(":hificore"))
    implementation(project(":misc:alacdecoder"))
    val composeBom = platform("androidx.compose:compose-bom:2025.05.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material3.adaptive:adaptive")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.collection:collection-ktx:1.5.0")
    implementation("androidx.concurrent:concurrent-futures-ktx:1.3.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.1")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.core:core-splashscreen:1.2.0")
    // Mod (Expressive batch 3): spring physics for tab selection.
    // AndroidX artifact, Apache-2.0 like the other AndroidX deps, so
    // AboutLibraries strict mode is satisfied from its POM and no
    // app/config/libraries entry is needed (same as taglib above).
    implementation("androidx.dynamicanimation:dynamicanimation:1.0.0")
    implementation("androidx.fragment:fragment-ktx:1.8.9")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.mediarouter:mediarouter:1.8.1")
    implementation("io.github.nift4.mediastorecompat:mediastorecompat:1.0.0-alpha33")
    // Mod: TagLib binding for writing tags / cover art / lyrics into audio files
    implementation("io.github.kyant0:taglib:1.0.6")
    val media3Version = "1.10.1"
    implementation("androidx.media3:media3-common-ktx:$media3Version")
    implementation("androidx.media3:media3-exoplayer:$media3Version")
    implementation("androidx.media3:media3-exoplayer-midi:$media3Version")
    implementation("androidx.media3:media3-session:$media3Version")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-guava:1.11.0")
    //implementation("androidx.paging:paging-runtime-ktx:3.2.1") TODO paged, partial, flow based library loading
    //implementation("androidx.paging:paging-guava:3.2.1") TODO do we have guava? do we need this?
    implementation("androidx.preference:preference-ktx:1.2.1")
    implementation("androidx.transition:transition-ktx:1.6.0") // <-- for predictive back TODO can we remove explicit dep now?
    implementation("com.mikepenz:aboutlibraries-compose-m3:$aboutLibsVersion")
    implementation("com.google.android.material:material:1.13.0")
    implementation("me.zhanghai.android.fastscroll:library:1.3.0")
    val coilVersion = "3.4.0"
    implementation("io.coil-kt.coil3:coil-compose:$coilVersion")
    lintChecks("io.coil-kt.coil3:coil-lint:$coilVersion")
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:6.1")
    //noinspection GradleDependency newer versions need java.nio which is api 26+
    //implementation("com.github.albfernandez:juniversalchardet:2.0.3") TODO
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    "baselineProfile"(project(":baselineprofile"))
    // --- below does not apply to release builds ---
    // Mod: LeakCanary removed; it dumped 55-113 MB heap files for an 11 kB
    // AndroidX Transition ThreadLocal leak with no real impact.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.17-beta-2")
    "userdebugImplementation"(kotlin("reflect", kotlinVersion)) // who thought String.invoke() is a good idea?????
    debugImplementation(kotlin("reflect", kotlinVersion))
}

fun String.runCommand(
    workingDir: File = File(".")
): String = providers.exec {
    setWorkingDir(workingDir)
    commandLine(split(' '))
}.standardOutput.asText.get().removeSuffixIfPresent("\n")

fun readProperties(propertiesFile: File) = Properties().apply {
    propertiesFile.inputStream().use { fis ->
        load(fis)
    }
}


// Mod: decode the fixed signing keystore from base64 text before packaging.
val decodeModKeystore by tasks.registering {
    val input = file("mod-signing.keystore.b64")
    val output = layout.buildDirectory.file("mod-signing.keystore")
    inputs.file(input)
    outputs.file(output)
    doLast {
        val out = output.get().asFile
        out.parentFile.mkdirs()
        out.writeBytes(
            Base64.getMimeDecoder().decode(input.readText())
        )
    }
}
tasks.configureEach {
    if (name == "packageDebug" || name == "validateSigningDebug") {
        dependsOn(decodeModKeystore)
    }
}

// TEMP DIAGNOSTIC - remove after use
tasks.configureEach {
    if (name.contains("compile") && name.contains("Kotlin")) {
        logging.addStandardErrorListener { msg ->
            val s = msg.toString()
            if (s.contains("e:") || s.contains("error:")) {
                println("::error::KOTLIN " + s.replace("\n", " | ").take(900))
            }
        }
        logging.addStandardOutputListener { msg ->
            val s = msg.toString()
            if (s.contains("e:") || s.contains("error:")) {
                println("::error::KOTLIN " + s.replace("\n", " | ").take(900))
            }
        }
    }
}
