import java.net.URI

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.androidx.room)
    alias(libs.plugins.kover)
}

// The release workflow passes the tag's version (android-v0.2.0 -> 0.2.0); local builds are 0.1.0.
val appVersion = providers.gradleProperty("reprise.versionName").getOrElse("0.1.0")
val releaseApiBaseUrl = "https://app.reprise.fyi/api/v1"

// MAJOR.MINOR.PATCH -> MAJOR * 1 000 000 + MINOR * 1 000 + PATCH, so every tag outranks the last.
fun versionCodeOf(version: String): Int {
    val parts = version.split('.').map { it.toInt() }
    require(parts.size == 3 && parts[1] < 1000 && parts[2] < 1000) { "Version must be MAJOR.MINOR.PATCH: $version" }
    return parts[0] * 1_000_000 + parts[1] * 1_000 + parts[2]
}

// The keystore reaches only the release workflow, from GitHub Environment secrets. Without it the
// release build is unsigned: CI still proves it builds, and nothing installable leaks out of it.
val keystorePath = providers.environmentVariable("ANDROID_KEYSTORE_PATH").orNull

android {
    namespace = "com.reprise.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "fyi.reprise.app"
        minSdk = 31
        targetSdk = 37
        versionCode = versionCodeOf(appVersion)
        versionName = appVersion
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "API_BASE_URL", "\"$releaseApiBaseUrl\"")
        manifestPlaceholders["shareHost"] = URI(releaseApiBaseUrl).host
        manifestPlaceholders["verifyShareLinks"] = "false"
    }

    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = providers.environmentVariable("ANDROID_KEYSTORE_PASSWORD").get()
                keyAlias = providers.environmentVariable("ANDROID_KEY_ALIAS").get()
                keyPassword = providers.environmentVariable("ANDROID_KEY_PASSWORD").get()
            }
        }
    }

    buildTypes {
        release {
            manifestPlaceholders["verifyShareLinks"] = "true"
            // R8 drops what the app never uses, most of material-icons-extended above all.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (keystorePath != null) signingConfig = signingConfigs.getByName("release")
        }
        debug {
            // The local API: the emulator's host by default; a phone over `adb reverse` passes
            // -Preprise.apiBaseUrl=http://localhost:8080/api/v1.
            val local = providers.gradleProperty("reprise.apiBaseUrl").getOrElse("http://10.0.2.2:8080/api/v1")
            buildConfigField("String", "API_BASE_URL", "\"$local\"")
            manifestPlaceholders["shareHost"] = URI(local).host
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Robolectric's FileDescriptor shadow reaches into the JDK on API 37.
        unitTests.all { it.jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED") }
    }

    lint {
        warningsAsErrors = true
        abortOnError = true
        // A library's own lint jar built for an older Lint (lifecycle-runtime today): Lint skips it
        // and says so. That is a tooling mismatch, not a finding in this code.
        disable += "ObsoleteLintCustomCheck"
    }
}

tasks.withType<Test>().configureEach {
    // Robolectric runs one test at a time per JVM, so the suite's length is its number of JVMs. One
    // core is left for Gradle; the cap keeps a laptop's memory in hand (each JVM takes about 1 GB).
    maxParallelForks = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 3)
    val contract = rootDir.resolve("../../contract")
    systemProperty("reprise.contract.dir", contract.absolutePath)
    inputs.file(contract.resolve("exercise-writes.json")).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file(contract.resolve("measurement-writes.json")).withPathSensitivity(PathSensitivity.RELATIVE)
}

// The exported schemas are committed: they are what the first migration is tested against (55b).
room {
    schemaDirectory("$projectDir/schemas")
}

// MigrationTest reads the schemas as assets. Robolectric sees the variant's assets, not the test
// source set's, so they ride in debug builds only (a few KB); release never carries them.
android.sourceSets
    .getByName("debug")
    .assets
    .srcDir("$projectDir/schemas")

dependencies {
    implementation(project(":core"))
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    ksp(libs.androidx.room.compiler)

    testImplementation(libs.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.turbine)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.work.testing)
    testImplementation(libs.androidx.room.testing)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.espresso.core)
}

// The 85 % gate on the spine (plan: Room, outbox, sync, auth and conflicts;
// 55b adds session, place and settings, spec §7). Kover 0.9 filters per
// report variant, not per rule, so the package gate is its own variant over the debug build.
kover {
    currentProject {
        createVariant("spine") { add("debug") }
    }
    reports {
        variant("spine") {
            filters {
                includes {
                    packages(
                        "com.reprise.app.data",
                        "com.reprise.app.auth",
                        "com.reprise.app.conflict",
                        "com.reprise.app.session",
                        "com.reprise.app.place",
                        "com.reprise.app.settings",
                        "com.reprise.app.routine",
                        "com.reprise.app.exercise",
                        "com.reprise.app.share",
                        "com.reprise.app.stats",
                        "com.reprise.app.recovery",
                        "com.reprise.app.measurement",
                        "com.reprise.app.reminder",
                        "com.reprise.app.tools",
                        "com.reprise.app.symptom",
                    )
                }
                excludes { classes("*_Impl", "*_Impl\$*", "com.reprise.app.data.api.KeystoreCipher") }
            }
            verify { rule { minBound(85) } }
        }
    }
}

tasks.named("check") { dependsOn("koverVerifySpine") }
