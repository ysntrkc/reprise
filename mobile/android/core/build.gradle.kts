plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.openapi.generator)
    alias(libs.plugins.kover)
}

kotlin {
    jvmToolchain(21)
    jvm()

    sourceSets {
        commonMain.dependencies {
            api(libs.kotlinx.serialization.json)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        jvmTest.dependencies {
            implementation(libs.junit.jupiter)
            // The web sorts names with localeCompare (ICU root); the app passes Android's own ICU.
            implementation(libs.icu4j)
        }
    }
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    // The shared rule cases (contract/README.md) sit at the repository root.
    val contract = rootDir.resolve("../../contract")
    systemProperty("reprise.contract.dir", contract.absolutePath)
    // The cases are read at run time, so they are an input: without this a changed case reuses a cached pass.
    inputs.dir(contract).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("contractCases")
}

kover {
    reports {
        filters {
            excludes { packages("com.reprise.core.api.model") }
        }
        verify {
            rule {
                minBound(85)
            }
        }
    }
}

// Models only, generated from the API contract and committed (spec §5.1). `scripts/check-api-models-current.sh`
// regenerates them and fails CI when the committed copy has drifted.
openApiGenerate {
    generatorName = "kotlin"
    inputSpec = rootDir.resolve("../../docs/openapi.json").absolutePath
    outputDir = layout.projectDirectory.asFile.absolutePath
    modelPackage = "com.reprise.core.api.model"
    packageName = "com.reprise.core.api"
    library.set("jvm-okhttp4")
    globalProperties = mapOf("models" to "", "modelDocs" to "false", "modelTests" to "false")
    // Sync rows are flat documents the mirror stores as they arrive (plan P1), not typed objects.
    schemaMappings = mapOf("ChangeResponse" to "kotlinx.serialization.json.JsonObject")
    typeMappings = mapOf("AnyType" to "JsonElement", "UUID" to "kotlin.String", "number" to "kotlin.Double")
    importMappings = mapOf("JsonElement" to "kotlinx.serialization.json.JsonElement")
    configOptions =
        mapOf(
            "serializationLibrary" to "kotlinx_serialization",
            "dateLibrary" to "string",
            "enumPropertyNaming" to "UPPERCASE",
            "omitGradleWrapper" to "true",
            "sourceFolder" to "src/commonMain/kotlin",
        )
}
