import com.android.build.api.artifact.ScopedArtifact
import com.android.build.api.variant.DeviceTestBuilder
import com.android.build.api.variant.ScopedArtifacts
import org.gradle.process.ExecOperations
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.DataInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.inject.Inject

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

/**
 * What the release build keeps for the tests on a phone when they run against it
 * (-PandroidTestBuildType=release): `traced`, exactly what the test APK calls in it, found by R8's
 * TraceReferences; or `listed`, the hand-kept proguard-androidtest.pro, the way back.
 */
val releaseTestKeeps: String = providers.gradleProperty("androidTestReleaseKeeps").getOrElse("traced")
check(releaseTestKeeps in setOf("traced", "listed")) { "androidTestReleaseKeeps is traced or listed, not $releaseTestKeeps" }

/** R8's TraceReferences, for [TraceAndroidTestReferences]. */
val traceReferencesTool: Configuration by configurations.creating {
    isCanBeConsumed = false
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
            // What the tests on a phone call in the app, kept only when they run against this build:
            // traced from the tests themselves (traceReleaseAndroidTestReferences, below), or with
            // -PandroidTestReleaseKeeps=listed the hand-kept list used before, the way back.
            if (testBuildType == "release" && releaseTestKeeps == "listed") proguardFiles("proguard-androidtest.pro")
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

    // The tests on a phone run inside the app's process and call the app by name; shrinking keeps
    // only what the app itself uses, so when they run against the release build it also keeps what
    // the test APK calls in it, and nothing else: traced from the test APK's own classes (the tests,
    // the runner and the libraries only they use) into everything the release build shrinks. Only
    // when the release build is the one tested; a build for Google Play never has these rules.
    val sdk = sdkComponents
    onVariants(selector().withBuildType("release")) { variant ->
        val deviceTest = variant.deviceTests[DeviceTestBuilder.ANDROID_TEST_TYPE] ?: return@onVariants
        if (releaseTestKeeps != "traced") return@onVariants
        val name = variant.name.replaceFirstChar(Char::titlecase)
        val trace = tasks.register<TraceAndroidTestReferences>("trace${name}AndroidTestReferences") {
            tool.from(traceReferencesTool)
            library.set(sdk.bootClasspath)
            keepRules.set(layout.buildDirectory.file("outputs/androidTest-keep-rules/${variant.name}/traced.pro"))
        }
        variant.artifacts.forScope(ScopedArtifacts.Scope.ALL).use(trace).toGet(
            ScopedArtifact.CLASSES,
            TraceAndroidTestReferences::appJars,
            TraceAndroidTestReferences::appDirs,
        )
        deviceTest.artifacts.forScope(ScopedArtifacts.Scope.ALL).use(trace).toGet(
            ScopedArtifact.CLASSES,
            TraceAndroidTestReferences::testJars,
            TraceAndroidTestReferences::testDirs,
        )
        variant.proguardFiles.add(trace.flatMap { it.keepRules })
    }
}

/**
 * The keep rules for exactly what the test APK calls in the release build. The test APK carries
 * only what the app doesn't (AGP leaves out every class the app has), so its own classes are those
 * of the tests' classes and libraries that the app lacks; R8's TraceReferences lists every class,
 * method and field of the app's they reach, the ones they override included, as keep rules. The
 * names stay as written, so the test APK finds them however the rest of the app is renamed;
 * everything else is shrunk, optimized and renamed as Google Play's build is.
 */
@CacheableTask
abstract class TraceAndroidTestReferences : DefaultTask() {
    /** The test APK's classes before AGP leaves out the app's. */
    @get:Classpath
    abstract val testJars: ListProperty<RegularFile>

    @get:Classpath
    abstract val testDirs: ListProperty<Directory>

    /** Everything the release build shrinks: the app and its libraries. */
    @get:Classpath
    abstract val appJars: ListProperty<RegularFile>

    @get:Classpath
    abstract val appDirs: ListProperty<Directory>

    /** Android's own classes, which nobody shrinks. */
    @get:Classpath
    abstract val library: ListProperty<RegularFile>

    @get:Classpath
    abstract val tool: ConfigurableFileCollection

    @get:OutputFile
    abstract val keepRules: RegularFileProperty

    @get:Inject
    abstract val execOperations: ExecOperations

    @TaskAction
    fun trace() {
        val work = temporaryDir.apply {
            deleteRecursively()
            mkdirs()
        }
        val targets = appJars.get().map { it.asFile } +
            appDirs.get().mapIndexed { index, dir -> jarOf(dir.asFile, File(work, "app-$index.jar")) }
        val appClasses = HashSet<String>()
        for (jar in targets) {
            ZipFile(jar).use { zip -> zip.entries().asSequence().map { it.name }.filter(::isClass).forEach(appClasses::add) }
        }
        val source = File(work, "test-apk.jar")
        ZipOutputStream(source.outputStream().buffered()).use { out ->
            val written = HashSet<String>()
            fun add(name: String, bytes: () -> ByteArray) {
                if (!isClass(name) || name in appClasses || !written.add(name)) return
                out.putNextEntry(ZipEntry(name))
                out.write(bytes())
                out.closeEntry()
            }
            for (jar in testJars.get()) {
                ZipFile(jar.asFile).use { zip ->
                    for (entry in zip.entries().asSequence()) add(entry.name) { zip.getInputStream(entry).use { it.readBytes() } }
                }
            }
            for (dir in testDirs.get().map { it.asFile }) {
                dir.walkTopDown().filter { it.isFile }.forEach { add(it.relativeTo(dir).invariantSeparatorsPath, it::readBytes) }
            }
        }
        check(classCount(source) > 0) { "The test APK has no classes of its own to trace" }
        val output = keepRules.get().asFile
        output.parentFile.mkdirs()
        execOperations.javaexec {
            classpath = tool
            mainClass.set("com.android.tools.r8.tracereferences.TraceReferences")
            maxHeapSize = "2g"
            args("--keep-rules", "--output", output.path, "--source", source.path)
            for (target in targets) args("--target", target.path)
            for (lib in library.get()) args("--lib", lib.asFile.path)
            // A class the test APK's libraries name but nobody ships (an optional dependency) is no reason to stop.
            args("--map-diagnostics", "error", "warning")
        }
        val traced = output.readLines().count { it.startsWith("-keep") }
        val names = namesStayingTogether(output.readLines(), hierarchy(targets))
        output.appendText(
            names.joinToString("\n", prefix = "\n# What a kept class shares a package with, kept in it.\n", postfix = "\n") {
                "-keepnames class $it"
            },
        )
        logger.lifecycle("Traced $traced keep rules for the tests on a phone, and kept ${names.size} names beside them.")
    }

    /**
     * The classes whose names must stay for the kept ones to load. A kept class keeps its name and
     * its package, and its access as written; a class it extends, or one that extends it, may be
     * package-private (Kotlin's multi-file facades: `CollectionsKt` over `CollectionsKt__IterablesKt`
     * and the classes between them). R8 would move such a class out of the package and make it
     * public; next to a kept one it can't, so every supertype of a kept class, and every class
     * extending a kept class that isn't public, keeps its name and stays where it is. They are still
     * shrunk and optimized.
     */
    private fun namesStayingTogether(rules: List<String>, types: Map<String, TypeInfo>): Set<String> {
        val kept = rules.mapNotNull { KEPT.find(it)?.groupValues?.get(1) }.toSet()
        fun supertypes(name: String): Set<String> {
            val seen = LinkedHashSet<String>()
            val next = ArrayDeque(types[name]?.supertypes.orEmpty())
            while (next.isNotEmpty()) {
                val type = next.removeFirst()
                if (type in types && seen.add(type)) next.addAll(types.getValue(type).supertypes)
            }
            return seen
        }
        val hidden = kept.filter { types[it]?.isPublic == false }.toSet()
        val names = sortedSetOf<String>()
        for (name in kept) names += supertypes(name)
        for (name in types.keys) {
            val above = supertypes(name)
            if (above.any { it in hidden }) {
                names += name
                names += above
            }
        }
        return names - kept
    }

    private class TypeInfo(val isPublic: Boolean, val supertypes: List<String>)

    /** Each class of [jars] by its name as keep rules write it, with its access and its supertypes. */
    private fun hierarchy(jars: List<File>): Map<String, TypeInfo> {
        val types = HashMap<String, TypeInfo>()
        for (jar in jars) {
            ZipFile(jar).use { zip ->
                for (entry in zip.entries().asSequence().filter { isClass(it.name) }) {
                    val read = zip.getInputStream(entry).use { readType(it.readBytes()) } ?: continue
                    types.putIfAbsent(read.first, read.second)
                }
            }
        }
        return types
    }

    /** A class file's own name, whether it is public, and its superclass and interfaces. */
    private fun readType(bytes: ByteArray): Pair<String, TypeInfo>? {
        val data = DataInputStream(bytes.inputStream())
        if (data.readInt() != CLASS_MAGIC) return null
        data.readUnsignedShort()
        data.readUnsignedShort()
        val count = data.readUnsignedShort()
        val utf8 = arrayOfNulls<String>(count)
        val classNames = IntArray(count)
        var index = 1
        while (index < count) {
            when (val tag = data.readUnsignedByte()) {
                1 -> utf8[index] = data.readUTF()
                7 -> classNames[index] = data.readUnsignedShort()
                8, 16, 19, 20 -> data.readUnsignedShort()
                3, 4, 9, 10, 11, 12, 17, 18 -> data.readInt()
                5, 6 -> {
                    data.readLong()
                    index++
                }
                15 -> {
                    data.readUnsignedByte()
                    data.readUnsignedShort()
                }
                else -> error("Unknown constant $tag in a class file")
            }
            index++
        }
        fun name(classIndex: Int): String? = utf8.getOrNull(classNames.getOrElse(classIndex) { 0 })?.replace('/', '.')
        val access = data.readUnsignedShort()
        val own = name(data.readUnsignedShort()) ?: return null
        val supertypes = listOfNotNull(name(data.readUnsignedShort())) +
            List(data.readUnsignedShort()) { name(data.readUnsignedShort()) }.filterNotNull()
        return own to TypeInfo((access and ACC_PUBLIC) != 0, supertypes)
    }

    private companion object {
        val KEPT = Regex("""^-keep\S* (?:class|interface|enum|@interface) (\S+)""")
        const val CLASS_MAGIC = 0xCAFEBABE.toInt()
        const val ACC_PUBLIC = 0x0001
    }

    private fun isClass(name: String): Boolean =
        name.endsWith(".class") && !name.startsWith("META-INF/") && !name.endsWith("module-info.class")

    private fun classCount(jar: File): Int = ZipFile(jar).use { it.size() }

    private fun jarOf(dir: File, jar: File): File {
        ZipOutputStream(jar.outputStream().buffered()).use { out ->
            if (dir.isDirectory) {
                dir.walkTopDown().filter { it.isFile }.forEach { file ->
                    out.putNextEntry(ZipEntry(file.relativeTo(dir).invariantSeparatorsPath))
                    file.inputStream().use { it.copyTo(out) }
                    out.closeEntry()
                }
            }
        }
        return jar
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
    implementation(libs.androidx.compose.runtime.retain)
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
    // Forms made again with the screen (FormsComeBackTest): Compose's own test rule finds them on the
    // app's own activity, so no test activity (ui-test-manifest) is added; Espresso-Intents stands in
    // for the file picker.
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.espresso.intents)

    addProvider(traceReferencesTool.name, libs.r8)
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
