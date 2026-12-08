import ru.vyarus.gradle.plugin.animalsniffer.AnimalSniffer

// Values and engines, in pure Kotlin: no Android here, so they run and are tested on the JVM.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.android.lint)
}

dependencies {
    // Stored JSON is read into trees that keep a number's text as written (KeptJson.kt).
    api(libs.kotlinx.serialization.json)
}

val shared = rootDir.resolve("../shared")

// What a subscription can be (its services, codes, groups and billing cycles), exported by the iOS
// app's SubscriptionCatalogExportTests to shared/catalog/subscriptions/ and copied into the module's
// resources as it is built: the one copy, never a list of Android's own (core.subscriptions).
val subscriptionCatalog = tasks.register<Sync>("subscriptionCatalogResources") {
    from(shared.resolve("catalog/subscriptions")) {
        include("*.json")
        into("com/ar/dosarcusina/core/subscriptions")
    }
    into(layout.buildDirectory.dir("subscription-catalog"))
}
// What a personal document can be (its types, variants, names and the app's rules on them), exported
// by the iOS app's DocumentCatalogExportTests to shared/catalog/documents/ and copied into the module's
// resources as it is built: the one copy, read by core.documents.DocumentTypeCatalog for the whole app.
val documentCatalog = tasks.register<Sync>("documentCatalogResources") {
    from(shared.resolve("catalog/documents")) {
        include("*.json")
        into("com/ar/dosarcusina/core/documents")
    }
    into(layout.buildDirectory.dir("document-catalog"))
}
// The one copy: shared/travel/*.json (what a traveller carries, the countries and the document
// types' travel data, exported by the iOS TravelExportTests) goes into the module's resources as
// it is built, so the trip check reads the rules the iOS app exported, never ones of its own.
val travelResources = tasks.register<Sync>("travelResources") {
    from(shared.resolve("travel")) {
        include("*.json")
        into("com/ar/dosarcusina/core/readiness")
    }
    into(layout.buildDirectory.dir("travel-resources"))
}
// The words capture's shared readers look for that are no one kind's (what a line of work is that is
// never a part), exported by the iOS app's CaptureLexiconExportTests to shared/catalog/capture/:
// the one copy, never a list of Android's own (core.capture).
val captureLexicon = tasks.register<Sync>("captureLexiconResources") {
    from(shared.resolve("catalog/capture")) {
        include("*.json")
        into("com/ar/dosarcusina/core/capture")
    }
    into(layout.buildDirectory.dir("capture-lexicon"))
}
sourceSets.main {
    resources.srcDir(subscriptionCatalog)
    resources.srcDir(documentCatalog)
    resources.srcDir(travelResources)
    resources.srcDir(captureLexicon)
}

// The tests read the iOS app's answers from the repository's shared/test-vectors/.
tasks.test {
    inputs.dir(shared.resolve("test-vectors")).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("vectors")
    inputs.dir(shared.resolve("catalog/subscriptions")).withPathSensitivity(PathSensitivity.RELATIVE)
        .withPropertyName("subscriptionCatalog")
    inputs.dir(shared.resolve("catalog/documents")).withPathSensitivity(PathSensitivity.RELATIVE)
        .withPropertyName("documentCatalog")
    inputs.dir(shared.resolve("catalog/capture")).withPathSensitivity(PathSensitivity.RELATIVE)
        .withPropertyName("captureCatalog")
    systemProperty("dosar.shared", shared.canonicalPath)
}

// Proof that the Animal Sniffer check (set up for every pure Kotlin module in the root build) holds
// the code to Android 11: two fixtures apart from the app's code, each a source set of its own that
// nothing ships. src/apiFixtureLacking calls what Android 11 lacks, and the check must find exactly
// that; src/apiFixturePresent does the same work with what Android 11 has, and the check must pass.
// A check that finds nothing in the first (a signature that didn't load, a checker that can't read
// the classes and so reports nothing) fails here, instead of passing every pull request quietly.
val apiFixtureLacking: SourceSet = sourceSets.create("apiFixtureLacking")
val apiFixturePresent: SourceSet = sourceSets.create("apiFixturePresent")
dependencies {
    apiFixtureLacking.implementationConfigurationName(kotlin("stdlib"))
    apiFixturePresent.implementationConfigurationName(kotlin("stdlib"))
}
val lackingCheck = tasks.named<AnimalSniffer>("animalsnifferApiFixtureLacking") {
    // What it finds is read by the self-test below, not a failure of the build.
    ignoreFailures = true
}
val presentCheck = tasks.named<AnimalSniffer>("animalsnifferApiFixturePresent")
val animalsnifferSelfTest = tasks.register("animalsnifferSelfTest") {
    group = "verification"
    description = "Checks that Animal Sniffer fails on a call Android 11 lacks and passes without it."
    dependsOn(lackingCheck, presentCheck)
    val found = lackingCheck.flatMap { it.reports.csv.outputLocation }
    val lacking = "String Character.toString(int)"
    doLast {
        val report = found.get().asFile
        val lines = if (report.isFile) report.readLines().filter { it.isNotBlank() } else emptyList()
        check(lines.size == 1 && lacking in lines.single()) {
            "Animal Sniffer should find exactly $lacking in src/apiFixtureLacking, and found " +
                (if (lines.isEmpty()) "nothing" else lines.joinToString("; ")) +
                ": the check of the pure Kotlin modules isn't working."
        }
        logger.lifecycle("Animal Sniffer found $lacking in the lacking fixture and nothing in the other.")
    }
}
tasks.named("check") { dependsOn(animalsnifferSelfTest) }
