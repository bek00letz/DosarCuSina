package com.ar.dosarcusina.app.capture

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.capture.CaptureCameraPreviewSlot
import com.ar.dosarcusina.ui.capture.CapturePortsRegistry
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSContinuousShape
import com.ar.dosarcusina.ui.ds.DSEmptyState
import com.ar.dosarcusina.ui.ds.DSPrimaryButton
import com.ar.dosarcusina.ui.ds.DSSecondaryButton
import com.ar.dosarcusina.ui.ds.DSSheetTopBar
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSToastCenter
import com.ar.dosarcusina.ui.ds.LocalToastCenter
import com.ar.dosarcusina.ui.ds.OtherAppTask
import com.ar.dosarcusina.ui.ds.OtherApps
import com.ar.dosarcusina.ui.ds.rememberOtherAppLauncher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

private val VIEWFINDER_RADIUS = 16.dp
private const val CAPTURE_JPEG_QUALITY = 90

/**
 * Live CameraX document scanner slot supporting multi-page capture with automatic page
 * quadrilateral detection and planar perspective flattening.
 */
object CameraXCapturePreviewSlot : CaptureCameraPreviewSlot {
    @Composable
    override fun Content(
        onPagesCaptured: (List<ByteArray>) -> Unit,
        onCancel: () -> Unit,
        onError: (String) -> Unit,
    ) {
        val context = LocalContext.current
        val toasts = LocalToastCenter.current
        val cameraAvailable = remember(context) { CapturePortsRegistry.isCameraAvailable(context) }
        var hasPermission by remember {
            mutableStateOf(
                ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED,
            )
        }
        var permissionRequested by remember { mutableStateOf(false) }

        val permissionLauncher = rememberOtherAppLauncher(
            OtherAppTask.PERMISSION,
            ActivityResultContracts.RequestPermission(),
        ) { granted ->
            permissionRequested = true
            hasPermission = granted
        }

        LaunchedEffect(cameraAvailable, hasPermission) {
            if (cameraAvailable && !hasPermission && !permissionRequested) {
                permissionLauncher.launch(Manifest.permission.CAMERA)
            }
        }

        Column(modifier = Modifier.fillMaxSize().background(DS.colors.background)) {
            DSSheetTopBar(
                title = Word.app("Fotografiază un document").written(),
                cancelTitle = Word.app("Închide").written(),
            )
            when {
                !cameraAvailable -> CameraUnavailableContent(onCancel = onCancel)
                !hasPermission -> CameraPermissionContent(
                    onRequestPermission = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                    onOpenSettings = { openAppSettings(context, toasts) },
                    onCancel = onCancel,
                )
                else -> CameraXScannerContent(
                    onPagesCaptured = onPagesCaptured,
                    onCancel = onCancel,
                    onError = onError,
                )
            }
        }
    }
}

@Composable
private fun CameraUnavailableContent(onCancel: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize().padding(DSSpace.m)) {
        DSEmptyState(
            title = Word.app("Fotografiază un document").written(),
            message = Word.app("Alege o poză").written(),
            symbol = DSSymbol.CAMERA,
            modifier = Modifier.weight(1f),
        )
        DSSecondaryButton(
            title = Word.app("Închide").written(),
            onClick = onCancel,
        )
    }
}

@Composable
private fun CameraPermissionContent(
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(DSSpace.m),
        verticalArrangement = Arrangement.spacedBy(DSSpace.s),
    ) {
        DSEmptyState(
            title = Word.app("Fotografiază un document").written(),
            message = Word.app("Pagina se îndreaptă singură. Poți face mai multe pagini.").written(),
            symbol = DSSymbol.CAMERA,
            actionTitle = Word.app("Fotografiază documentul").written(),
            onAction = onRequestPermission,
            modifier = Modifier.weight(1f),
        )
        DSSecondaryButton(
            title = Word.app("Deschide Setările").written(),
            onClick = onOpenSettings,
        )
        DSSecondaryButton(
            title = Word.app("Închide").written(),
            onClick = onCancel,
        )
    }
}

@Composable
private fun CameraXScannerContent(
    onPagesCaptured: (List<ByteArray>) -> Unit,
    onCancel: () -> Unit,
    onError: (String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }

    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var capturedPages by remember { mutableStateOf<List<ByteArray>>(emptyList()) }
    var isTakingPhoto by remember { mutableStateOf(false) }
    val photoFailedMessage = Word.app("Poza nu s-a putut deschide. Încearcă din nou.").written()

    val previewView = remember(context) { PreviewView(context) }

    var boundProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }

    DisposableEffect(lifecycleOwner, previewView) {
        bindCameraUseCases(
            context = context,
            lifecycleOwner = lifecycleOwner,
            previewView = previewView,
            mainExecutor = mainExecutor,
            onBound = { provider, capture ->
                boundProvider = provider
                imageCapture = capture
            },
            onFailure = { onError(photoFailedMessage) },
        )
        onDispose {
            boundProvider?.unbindAll()
            boundProvider = null
            imageCapture = null
        }
    }

    ScannerControlsLayout(
        previewView = previewView,
        capturedPages = capturedPages,
        isTakingPhoto = isTakingPhoto,
        onShutter = {
            val capture = imageCapture ?: return@ScannerControlsLayout
            if (isTakingPhoto) return@ScannerControlsLayout
            isTakingPhoto = true
            takeWarpedPhoto(
                capture = capture,
                mainExecutor = mainExecutor,
                scope = scope,
                onCaptured = { bytes ->
                    isTakingPhoto = false
                    if (bytes != null) capturedPages = capturedPages + bytes else onError(photoFailedMessage)
                },
                onFailure = {
                    isTakingPhoto = false
                    onError(photoFailedMessage)
                },
            )
        },
        onContinue = { onPagesCaptured(capturedPages) },
        onCancel = onCancel,
    )
}

@Suppress("LongParameterList")
private fun bindCameraUseCases(
    context: Context,
    lifecycleOwner: androidx.lifecycle.LifecycleOwner,
    previewView: PreviewView,
    mainExecutor: java.util.concurrent.Executor,
    onBound: (ProcessCameraProvider, ImageCapture) -> Unit,
    onFailure: () -> Unit,
) {
    val providerFuture = ProcessCameraProvider.getInstance(context)
    providerFuture.addListener(
        {
            runCatching {
                val provider = providerFuture.get()
                val preview = Preview.Builder().build().apply { surfaceProvider = previewView.surfaceProvider }
                val capture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                    .build()
                provider.unbindAll()
                provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture)
                onBound(provider, capture)
            }.onFailure { onFailure() }
        },
        mainExecutor,
    )
}

private fun takeWarpedPhoto(
    capture: ImageCapture,
    mainExecutor: java.util.concurrent.Executor,
    scope: kotlinx.coroutines.CoroutineScope,
    onCaptured: (ByteArray?) -> Unit,
    onFailure: () -> Unit,
) {
    capture.takePicture(
        mainExecutor,
        object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                scope.launch {
                    val bytes = withContext(Dispatchers.Default) { image.use(::warpCapturedFrame) }
                    onCaptured(bytes)
                }
            }

            override fun onError(exception: ImageCaptureException) {
                onFailure()
            }
        },
    )
}

@Composable
private fun ScannerControlsLayout(
    previewView: PreviewView,
    capturedPages: List<ByteArray>,
    isTakingPhoto: Boolean,
    onShutter: () -> Unit,
    onContinue: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(DSSpace.m),
        verticalArrangement = Arrangement.spacedBy(DSSpace.m),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(DSContinuousShape(VIEWFINDER_RADIUS))
                .background(DS.colors.fill),
        ) {
            AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
            if (capturedPages.isNotEmpty()) {
                DSText(
                    text = Word.app("%lld pagini", Word.count(capturedPages.size)).written(),
                    style = DSTextStyle.CAPTION_EMPHASIZED,
                    color = DS.colors.label,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(DSSpace.s)
                        .clip(DSContinuousShape(DSSpace.s))
                        .background(DS.colors.surface)
                        .padding(horizontal = DSSpace.s, vertical = DSSpace.xs),
                )
            }
        }
        DSText(
            text = Word.app("Pagina se îndreaptă singură. Poți face mai multe pagini.").written(),
            style = DSTextStyle.FOOTNOTE,
            color = DS.colors.secondaryLabel,
        )
        ScannerFooterButtons(
            hasPages = capturedPages.isNotEmpty(),
            isTakingPhoto = isTakingPhoto,
            onShutter = onShutter,
            onContinue = onContinue,
            onCancel = onCancel,
        )
    }
}

@Composable
private fun ScannerFooterButtons(
    hasPages: Boolean,
    isTakingPhoto: Boolean,
    onShutter: () -> Unit,
    onContinue: () -> Unit,
    onCancel: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(DSSpace.s),
    ) {
        if (!hasPages) {
            DSSecondaryButton(
                title = Word.app("Închide").written(),
                onClick = onCancel,
                modifier = Modifier.weight(1f),
            )
            DSPrimaryButton(
                title = Word.app("Fotografiază documentul").written(),
                onClick = onShutter,
                enabled = !isTakingPhoto,
                symbol = DSSymbol.CAMERA,
                modifier = Modifier.weight(1f),
            )
        } else {
            DSSecondaryButton(
                title = Word.app("Fotografiază").written(),
                onClick = onShutter,
                enabled = !isTakingPhoto,
                symbol = DSSymbol.CAMERA,
                modifier = Modifier.weight(1f),
            )
            DSPrimaryButton(
                title = Word.app("Continuă").written(),
                onClick = onContinue,
                enabled = !isTakingPhoto,
                symbol = DSSymbol.DONE,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

private fun warpCapturedFrame(imageProxy: ImageProxy): ByteArray? {
    val upright = CaptureInputProcessor.imageProxyToPixelBuffer(imageProxy) ?: return null
    val quad = PageQuadDetector.detect(upright)
    val flattened = if (quad != null) PagePerspectiveWarp.warp(upright, quad) else upright
    val scaled = PagePerspectiveWarp.scaleToLongEdge(
        flattened,
        longEdge = PagePerspectiveWarp.READABLE_LONG_EDGE,
        direction = PagePerspectiveWarp.ScaleDirection.UP,
    )
    return encodeBufferAsJpeg(scaled)
}

internal fun encodeBufferAsJpeg(buffer: CapturePixelBuffer, quality: Int = CAPTURE_JPEG_QUALITY): ByteArray {
    val bitmap = PagePerspectiveWarp.toBitmap(buffer)
    return try {
        ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
            out.toByteArray()
        }
    } finally {
        bitmap.recycle()
    }
}

/** The app's page in the phone's settings, where the camera's permission is turned on again. */
private fun openAppSettings(context: Context, toasts: DSToastCenter?) {
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", context.packageName, null),
    )
    OtherApps.open(context, toasts, OtherAppTask.PHONE_SETTINGS, intent)
}
