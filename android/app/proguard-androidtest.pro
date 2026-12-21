# Only when the tests on a phone run against the release build (-PandroidTestBuildType=release),
# never in a build for Google Play: what the tests in src/androidTest call in the app, which the test
# APK reaches by name. Everything else, PDFBox included, is shrunk exactly as Play's build is.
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
-keep class com.ar.dosarcusina.app.phone.ShareFileProvider { *; }
-keep class com.ar.dosarcusina.app.phone.ShareFileProvider$* { *; }
-keep class com.ar.dosarcusina.app.graph.OpenBinder { *; }
-keep class com.ar.dosarcusina.app.graph.AppPlaces { *; }
-keep class com.ar.dosarcusina.ui.settings.BackupOperations { *; }
-keep class com.ar.dosarcusina.ui.shell.** { *; }
-keep class kotlinx.serialization.json.** { *; }
# The Kotlin and coroutines code the tests share with the app (the test APK has no copy of its own).
-keep class kotlin.** { *; }
-keep class kotlinx.coroutines.** { *; }
# The libraries the test runner shares with the app, which its APK leaves out because the app has
# them (androidx.test's runner traces through androidx.tracing; its core reaches lifecycle and futures).
-keep class androidx.tracing.** { *; }
-keep class androidx.lifecycle.** { *; }
-keep class androidx.concurrent.futures.** { *; }
-keep class com.google.common.util.concurrent.ListenableFuture { *; }
