# The way back, kept switched off: the hand-kept list of what the tests in src/androidTest call in
# the app, used only with -PandroidTestBuildType=release -PandroidTestReleaseKeeps=listed, never in a
# build for Google Play. By default the release build keeps exactly what the test APK calls, traced
# from it (TraceAndroidTestReferences in build.gradle.kts), and shrinks everything else as Play's does.
-keep class com.ar.dosarcusina.ui.capture.CapturePortsRegistry { *; }
-keep class com.ar.dosarcusina.ui.capture.CaptureProcessingPort { *; }
-keep class com.ar.dosarcusina.ui.capture.CapturePayload { *; }
-keep class com.ar.dosarcusina.ui.capture.CapturePayload$* { *; }
-keep class com.ar.dosarcusina.core.capture.CaptureResult { *; }
-keep class com.ar.dosarcusina.core.capture.RecognizedLine { *; }
-keep class com.ar.dosarcusina.app.capture.PDFTextLines { *; }
-keep class com.ar.dosarcusina.app.capture.PdfTextExtraction { *; }
-keep class com.ar.dosarcusina.app.capture.PDFTextCoverage { *; }
-keep class com.ar.dosarcusina.ui.dosar.PdfDetails { *; }
-keep class com.ar.dosarcusina.app.MainActivity { *; }
-keep class com.ar.dosarcusina.app.MainModel { *; }
-keep class com.ar.dosarcusina.app.DosarApplicationKt { *; }
-keep class com.ar.dosarcusina.app.graph.AppGraph { *; }
-keep class com.ar.dosarcusina.app.graph.BinderState { *; }
-keep class com.ar.dosarcusina.app.graph.BinderState$* { *; }
-keep class com.ar.dosarcusina.app.phone.PhonePreferences { *; }
-keep class com.ar.dosarcusina.app.graph.OpenBinder { *; }
-keep class com.ar.dosarcusina.app.graph.AppPlaces { *; }
-keep class com.ar.dosarcusina.ui.settings.BackupOperations { *; }
-keep class com.ar.dosarcusina.ui.shell.** { *; }
-keep class kotlinx.serialization.json.** { *; }
-keep class com.ar.dosarcusina.app.security.codes.** { *; }
-keep class com.ar.dosarcusina.app.security.KeystoreSecretSealer { *; }
-keep class com.ar.dosarcusina.core.text.SealedText { *; }
-keep class com.ar.dosarcusina.store.PersistenceLog { *; }
-keep class com.ar.dosarcusina.store.PersistenceLog$* { *; }
-keep class com.ar.dosarcusina.ui.locks.** { *; }
# The Kotlin and coroutines code the tests share with the app (the test APK has no copy of its own).
-keep class kotlin.** { *; }
-keep class kotlinx.coroutines.** { *; }
# The libraries the test runner shares with the app, which its APK leaves out because the app has
# them (androidx.test's runner traces through androidx.tracing; its core reaches lifecycle and futures).
-keep class androidx.tracing.** { *; }
-keep class androidx.lifecycle.** { *; }
-keep class androidx.concurrent.futures.** { *; }
-keep class com.google.common.util.concurrent.ListenableFuture { *; }
