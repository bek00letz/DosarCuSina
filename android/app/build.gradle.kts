import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.ar.dosarcusina.app"
    // The newest Android APIs, minor release included: Compose asks for 37.1 or later.
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        // The iPhone app's id, never the first Android version's (docs/DECISIONS.md, 2026-11-25).
        applicationId = "com.ar.dosarcusina.app"
        // Android 11, the one level the pure Kotlin modules are held to as well (Animal Sniffer).
        minSdk = libs.versions.android.min.sdk.get().toInt()
        targetSdk = 37
        versionCode = 2
        // The iPhone app's version (MARKETING_VERSION).
        versionName = "1.0"
        // Tests on a phone or emulator (src/androidTest), run by the android-launch job.
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // The upload key is read only from outside the repository: ~/.gradle/gradle.properties or the
    // environment (README, "Signing a release"). Without it the release build stays unsigned, as on GitHub.
    val upload = UploadKey.read { name -> providers.gradleProperty(name).orNull ?: System.getenv(name) }
    if (upload != null) {
        signingConfigs {
            create("upload") {
                storeFile = file(upload.storeFile)
                storePassword = upload.storePassword
                keyAlias = upload.keyAlias
                keyPassword = upload.keyPassword
            }
        }
    }

    // Which build the tests on a phone (src/androidTest) run against: the debug build, or with
    // -PandroidTestBuildType=release the release build shrunk as Google Play gets it, where a library's
    // classes and resources can go missing that the debug build keeps. The android-launch job runs both.
    testBuildType = providers.gradleProperty("androidTestBuildType").getOrElse("debug")

    buildTypes {
        release {
            if (upload != null) {
                signingConfig = signingConfigs.getByName("upload")
            } else if (testBuildType == "release") {
                // Only to install it for the tests on GitHub; a build for Play is signed with the upload key.
                signingConfig = signingConfigs.getByName("debug")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // What the tests on a phone call in the app, kept only when they run against this build.
            if (testBuildType == "release") proguardFiles("proguard-androidtest.pro")
        }
    }

    // The app writes Romanian on every phone (AppLocale, res/xml/locales_config.xml): only Romanian
    // resources ship, the libraries' other languages left out, and an app bundle never splits by
    // language, so a phone set to another language still gets every resource.
    androidResources {
        localeFilters += "ro"
    }
    bundle {
        language {
            enableSplit = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.all {
            it.useJUnitPlatform()
            // The tests read the iOS app's answers and the app's own resources from the repository.
            it.systemProperty("dosar.shared", rootDir.resolve("../shared").canonicalPath)
            it.systemProperty("dosar.appMain", file("src/main").canonicalPath)
            it.systemProperty("dosar.appTest", file("src/test").canonicalPath)
            // `-PwriteOcrPages` draws the reading tests' pages afresh into src/test/resources/ocr-pages.
            if (providers.gradleProperty("writeOcrPages").isPresent) {
                it.systemProperty("dosar.writeOcrPages", "1")
            }
            it.inputs.dir(rootDir.resolve("../shared/test-vectors/history"))
                .withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("historyVectors")
        }
    }

    // pdfbox-android's Bouncy Castle carries the tables of post-quantum ciphers as resource files
    // (about 8 MB unpacked); reading a PDF never uses them, and its classes stay as they are.
    packaging {
        resources {
            excludes += "org/bouncycastle/pqc/**"
        }
    }

    lint {
        lintConfig = rootProject.file("lint.xml")
        warningsAsErrors = true
        abortOnError = true
        checkReleaseBuilds = true
    }
}

// The store screenshots' household (shared/catalog/examples/screenshots.json, written by the iOS
// app's ExampleHouseholdExportTests) reaches the debug build alone, as an asset its
// ScreenshotStage reads; a release build carries none of it.
androidComponents {
    onVariants(selector().withBuildType("debug")) { variant ->
        variant.sources.assets?.addStaticSourceDirectory(rootDir.resolve("../shared/catalog/examples").path)
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        allWarningsAsErrors.set(true)
    }
}

dependencies {
    implementation(projects.core)
    implementation(projects.archive)
    // The built-in catalog, with shared/catalog/ in its resources.
    implementation(projects.catalog)
    // The household database and the one way it saves; the app opens it with Room's builder for
    // the phone (PhoneDatabases).
    implementation(projects.store)
    implementation(libs.room.runtime)
    implementation(libs.kotlinx.coroutines.core)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.animation)
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)

    implementation(libs.onnxruntime.android)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.androidx.exifinterface)
    constraints {
        // camera-view's AppCompat and the Fragment it brings, at current releases (libs.versions.toml).
        implementation(libs.androidx.appcompat)
        implementation(libs.androidx.fragment)
    }
    implementation(libs.pdfbox.android) {
        exclude(group = "org.bouncycastle", module = "bcpkix-jdk15to18")
    }

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.onnxruntime.jvm)
    testRuntimeOnly(libs.junit.platform.launcher)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}

// The unit tests open the binder's store on the JVM, as :store's own tests do: Room and the SQLite
// it bundles built for the machine running them. The phone's builds keep the phone's (the native
// SQLite of the phone's build loads only on Android).
val jvmForUnitTests = setOf(
    "room3-runtime",
    "room3-common",
    "room3-migration",
    "sqlite",
    "sqlite-async",
    "sqlite-bundled",
)
configurations
    .matching { it.name.endsWith("UnitTestRuntimeClasspath") }
    .configureEach {
        resolutionStrategy.eachDependency {
            val multiplatform = requested.group == "androidx.room3" || requested.group == "androidx.sqlite"
            if (multiplatform && requested.name in jvmForUnitTests) {
                useTarget("${requested.group}:${requested.name}-jvm:${requested.version}")
                because("the unit tests run on the JVM, not on a phone")
            }
        }
    }

/** The upload key's four settings, all present or none used. */
data class UploadKey(val storeFile: String, val storePassword: String, val keyAlias: String, val keyPassword: String) {
    companion object {
        fun read(value: (String) -> String?): UploadKey? {
            val values = listOf(
                "DOSAR_UPLOAD_STORE_FILE",
                "DOSAR_UPLOAD_STORE_PASSWORD",
                "DOSAR_UPLOAD_KEY_ALIAS",
                "DOSAR_UPLOAD_KEY_PASSWORD",
            ).map { value(it)?.takeIf(String::isNotBlank) }
            if (values.any { it == null }) return null
            val (file, storePassword, alias, keyPassword) = values.map { it!! }
            return UploadKey(file, storePassword, alias, keyPassword)
        }
    }
}
