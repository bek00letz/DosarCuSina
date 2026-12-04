import dev.detekt.gradle.extensions.DetektExtension
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import ru.vyarus.gradle.plugin.animalsniffer.AnimalSnifferExtension

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.lint) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.detekt) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.room) apply false
    alias(libs.plugins.animalsniffer) apply false
}

// The pure Kotlin modules are held to the API of the oldest Android the app runs on (its minSdk):
// the signature has to be that level's, so raising minSdk without it stops here.
val androidMinSdk = libs.versions.android.min.sdk.get()
val androidApiSignature = libs.android.api.signature.get()
check(androidApiSignature.module.name == "android-api-level-$androidMinSdk") {
    "${androidApiSignature.module} isn't Android $androidMinSdk's API, the app's minSdk: " +
        "use android-api-level-$androidMinSdk in gradle/libs.versions.toml."
}

// What the app ships never talks to anyone: no Google Play services, Firebase or ML Kit
// (docs/DECISIONS.md, 2026-11-25). A library that brings one in fails the build.
val forbiddenGroups = listOf(
    "com.google.android.gms",
    "com.google.firebase",
    "com.google.mlkit",
    "com.google.android.play",
    "com.google.android.datatransport",
)

subprojects {
    // detekt on every module, from one configuration: the Android counterpart of
    // scripts/architecture-check.sh grows in config/detekt/detekt.yml.
    apply(plugin = "dev.detekt")
    extensions.configure<DetektExtension> {
        buildUponDefaultConfig.set(true)
        config.setFrom(rootProject.file("config/detekt/detekt.yml"))
    }
    // The app's own rules (android/detekt-rules), on every module, the rules' own included, so
    // every module's configuration knows the `dosar` rule set.
    dependencies.add("detektPlugins", project(":detekt-rules"))

    configurations
        .matching { it.name == "runtimeClasspath" || it.name.endsWith("RuntimeClasspath") }
        .configureEach {
            val configurationName = name
            resolutionStrategy.eachDependency {
                val group = requested.group
                if (forbiddenGroups.any { group == it || group.startsWith("$it.") }) {
                    throw GradleException(
                        "$configurationName asks for $group:${requested.name}, which talks to Google. " +
                            "The app takes no SDK that talks to anyone (docs/DECISIONS.md, 2026-11-25).",
                    )
                }
            }
        }

    // The pure Kotlin modules: Java 17 bytecode, warnings as errors, JUnit on the JVM.
    pluginManager.withPlugin("org.jetbrains.kotlin.jvm") {
        extensions.configure<JavaPluginExtension> {
            sourceCompatibility = JavaVersion.VERSION_17
            targetCompatibility = JavaVersion.VERSION_17
        }
        extensions.configure<KotlinJvmProjectExtension> {
            compilerOptions {
                jvmTarget.set(JvmTarget.JVM_17)
                allWarningsAsErrors.set(true)
            }
        }
        tasks.withType<Test>().configureEach { useJUnitPlatform() }
        dependencies {
            "testImplementation"(platform(libs.junit.bom))
            "testImplementation"(libs.junit.jupiter)
            "testRuntimeOnly"(libs.junit.platform.launcher)
        }

        // They are built for the JVM, where Android Lint can't tell what Android lacks: Animal
        // Sniffer reads their compiled main code and fails on any call to the Java library that
        // Android 11 doesn't have (`animalsnifferMain`). Build-only `:detekt-rules` runs in Gradle
        // rather than on Android and is skipped. Proven by :core's animalsnifferSelfTest.
        if (path != ":detekt-rules") {
            apply(plugin = "ru.vyarus.animalsniffer")
            extensions.configure<AnimalSnifferExtension> {
                toolVersion = libs.versions.animal.sniffer.get()
                defaultTargets("main")
            }
            dependencies {
                "signature"(variantOf(libs.android.api.signature) { artifactType("signature") })
            }
        }
    }

    // Android Lint on the pure Kotlin modules, with the app's rules (lint.xml).
    pluginManager.withPlugin("com.android.lint") {
        extensions.configure<com.android.build.api.dsl.Lint> {
            lintConfig = rootProject.file("lint.xml")
            warningsAsErrors = true
            abortOnError = true
        }
    }
}
