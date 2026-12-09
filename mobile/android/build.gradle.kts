plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.androidx.room) apply false
    alias(libs.plugins.kover)
    alias(libs.plugins.spotless)
}

dependencies {
    kover(project(":core"))
    kover(project(":app"))
}

spotless {
    kotlin {
        target("**/*.kt")
        targetExclude("**/build/**", "**/core/api/model/**")
        ktlint(libs.versions.ktlint.get())
    }
    kotlinGradle {
        target("**/*.kts")
        targetExclude("**/build/**")
        ktlint(libs.versions.ktlint.get())
    }
}

// Gates from the 55a plan. Overall 80 % lines is here; the 85 % on `core` is in core/build.gradle.kts.
// The 85 % on app's data, auth and conflict packages is wired in Task 6, when those packages exist:
// Kover 0.9 filters per report variant, not per rule.
kover {
    reports {
        filters {
            excludes {
                packages("com.reprise.core.api.model")
                // Room's generated DAOs, and the Keystore cipher, which only an emulator can exercise
                // (KeystoreCipherTest is instrumented, and Kover measures the JVM unit tests).
                classes("*_Impl", "*_Impl\$*", "com.reprise.app.data.api.KeystoreCipher")
            }
        }
        verify {
            rule("overall") {
                minBound(80)
            }
        }
    }
}
