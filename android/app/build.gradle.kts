import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Signing material lives outside the repo. The example template at
// android/signing.properties.example documents the keys; the real
// file (android/signing.properties) is gitignored. When absent the
// release build silently falls through to the debug signing config so
// CI on a clean checkout still produces a working APK for smoke
// tests.
val signingPropertiesFile = rootProject.file("signing.properties")
val signingProperties =
    Properties().apply {
        if (signingPropertiesFile.exists()) {
            signingPropertiesFile.inputStream().use { load(it) }
        }
    }

val localPropertiesFile = rootProject.file("local.properties")
val localProperties =
    Properties().apply {
        if (localPropertiesFile.exists()) {
            localPropertiesFile.inputStream().use { load(it) }
        }
    }

// ── Version from Cargo.toml ─────────────────────────────────────
// Manager version follows the daemon version automatically so the
// two never drift.  Override via -PcargoVersion=X.Y.Z and
// -PversionCode=N from CI.
val cargoFile = rootProject.file("../Cargo.toml")

val auriyaVersionName: String by lazy {
    val explicit = project.findProperty("cargoVersion") as? String
    if (explicit != null) return@lazy explicit
    if (!cargoFile.exists()) return@lazy "0.0.0"
    val match = Regex("""^version\s*=\s*"([^"]+)"""", RegexOption.MULTILINE).find(cargoFile.readText())
    match?.groupValues?.get(1) ?: "0.0.0"
}

val auriyaVersionCode: Int by lazy {
    val explicit = project.findProperty("versionCode") as? String
    if (explicit != null) return@lazy explicit.toIntOrNull() ?: 1
    // Encode semver into an integer: MAJOR * 10000 + MINOR * 100 + PATCH
    val parts = auriyaVersionName.split(".").map { it.toIntOrNull() ?: 0 }
    when (parts.size) {
        3 -> parts[0] * 10000 + parts[1] * 100 + parts[2]
        2 -> parts[0] * 10000 + parts[1] * 100
        1 -> parts[0] * 10000
        else -> 1
    }
}

android {
    namespace = "dev.auriya.app"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    // Discover app locales from res/values-*/strings.xml so adding a new
    // translation folder enables it automatically without editing code.
    val localeQualifiers =
        file("src/main/res")
            .listFiles()
            ?.asSequence()
            ?.filter { dir ->
                dir.isDirectory &&
                    dir.name.startsWith("values-") &&
                    file("${dir.path}/strings.xml").exists()
            }?.map { it.name.removePrefix("values-") }
            ?.sorted()
            ?.toList()
            .orEmpty()

    val discoveredLocaleFilters =
        buildList {
            add("en")
            for (q in localeQualifiers) {
                add(q)
                if (q == "in") add("id")
                if (q.contains("-r")) add(q.substringBefore("-r"))
            }
        }.distinct()

    val discoveredSupportedTags =
        buildList {
            add("en")
            if ("in" in localeQualifiers || "id" in localeQualifiers) add("id")
            for (q in localeQualifiers) {
                val bcp47 =
                    when {
                        q.startsWith("b+") -> q.removePrefix("b+").replace("+", "-")
                        q == "in" -> "id"
                        else -> q.replace("-r", "-")
                    }
                if (bcp47 !in this) add(bcp47)
            }
        }

    defaultConfig {
        applicationId = "dev.auriya.app"
        minSdk = 33
        targetSdk = 37
        versionCode = auriyaVersionCode
        versionName = auriyaVersionName


        val discordClientId =
            (localProperties.getProperty("DISCORD_CLIENT_ID")
                ?: System.getenv("DISCORD_CLIENT_ID")
                ?: "").trim()
        val otaApiUrl =
            (project.findProperty("otaApiUrl") as? String
                ?: localProperties.getProperty("OTA_API_URL")
                ?: System.getenv("OTA_API_URL")
                ?: "").trim().trimEnd('/')
        resValue("string", "auriya_supported_locales", discoveredSupportedTags.joinToString(","))
        resValue("string", "discord_client_id", discordClientId)
        resValue("string", "ota_api_url", otaApiUrl)

        vectorDrawables.useSupportLibrary = true
    }

    androidResources {
        localeFilters += discoveredLocaleFilters
    }

    signingConfigs {
        if (signingProperties.isNotEmpty()) {
            create("release") {
                storeFile = signingProperties.getProperty("KEYSTORE_PATH")?.let { rootProject.file(it) }
                storePassword = signingProperties.getProperty("KEYSTORE_PASSWORD")
                keyAlias = signingProperties.getProperty("KEY_ALIAS")
                keyPassword = signingProperties.getProperty("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            vcsInfo.include = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig =
                if (signingProperties.isNotEmpty()) {
                    signingConfigs.getByName("release")
                } else {
                    signingConfigs.getByName("debug")
                }
        }
    }

    // Target-only split: Auriya's daemon is arm64, so that's all we
    // ship.  No universal APK needed — one arch, one APK.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a")
            isUniversalApk = false
        }
    }

    buildFeatures {
        compose = true
        resValues = true
        buildConfig = false
        aidl = false
        shaders = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    packaging {
        resources {
            excludes +=
                listOf(
                    "META-INF/*.kotlin_module",
                    "META-INF/*.version",
                    "META-INF/AL2.0",
                    "META-INF/LGPL2.1",
                    "META-INF/DEPENDENCIES",
                    "META-INF/NOTICE*",
                    "META-INF/LICENSE*",
                    "META-INF/INDEX.LIST",
                    "META-INF/io.netty.versions.properties",
                    "DebugProbesKt.bin",
                    "META-INF/proguard/**",
                    "META-INF/*.properties",
                    "kotlin/**",
                    "**.txt",
                    "**.proto",
                    "**/*.md",
                )
        }
        jniLibs {
            useLegacyPackaging = false
        }
    }

    // F-Droid friendly + smaller APK.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
        disable +=
            listOf(
                "MissingTranslation",
                "QueryAllPackagesPermission",
            )
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
        freeCompilerArgs.addAll(
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3ExpressiveApi",
            "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi",
        )
    }
}

dependencies {
    implementation(libs.kotlin.stdlib)
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    val composeBom = platform(libs.androidx.compose.bom)
    implementation(composeBom)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui.text.google.fonts)
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    implementation(libs.material.kolor)
    implementation(libs.androidx.graphics.shapes)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.libsu.core)
    implementation(libs.libsu.io)
    debugImplementation(libs.androidx.compose.ui.tooling)
    testImplementation("junit:junit:4.13.2")
}
