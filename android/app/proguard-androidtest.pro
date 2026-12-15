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
# The Kotlin and coroutines code the tests share with the app (the test APK has no copy of its own).
-keep class kotlin.** { *; }
-keep class kotlinx.coroutines.** { *; }
