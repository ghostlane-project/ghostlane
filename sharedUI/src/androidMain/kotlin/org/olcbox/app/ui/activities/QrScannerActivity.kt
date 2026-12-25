package org.olcbox.app.ui.activities

import kotlinx.coroutines.launch
import android.Manifest
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.olcbox.app.ui.components.CameraProblem
import org.olcbox.app.ui.components.QrScannerLayout
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import org.olcbox.app.ui.theme.AppTheme
import java.nio.ByteBuffer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class QrScannerActivity : ComponentActivity() {
    private val handled = AtomicBoolean(false)
    private lateinit var cameraExecutor: ExecutorService
    private val qrReader = MultiFormatReader().apply {
        setHints(
            mapOf(
                DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                DecodeHintType.TRY_HARDER to true
            )
        )
    }
    private var cameraProvider: ProcessCameraProvider? = null
    private var previewView: PreviewView? = null
    private var hasCameraPermission = false
    private var cameraStarted = false
    private var problem by mutableStateOf<CameraProblem?>(null)

    private val requestCameraPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            hasCameraPermission = true
            problem = null
            maybeStartCamera()
        } else {
            problem = CameraProblem.Refused
        }
    }

    private fun cameraAllowed(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    /** The app's own page in the system's settings, where a refused permission is given back. */
    private fun openAppSettings() {
        runCatching {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
            )
        }
    }

    /** Back from the settings: the answer may be another now. */
    override fun onResume() {
        super.onResume()
        if (problem == CameraProblem.Refused && cameraAllowed()) {
            hasCameraPermission = true
            problem = null
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // A turned phone builds the screen again, which is no reason to ask again.
        outState.putBoolean(STATE_REFUSED, problem == CameraProblem.Refused)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        cameraExecutor = Executors.newSingleThreadExecutor()
        // Always dark, whatever the phone's theme: light icons on the bars.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )

        if (savedInstanceState?.getBoolean(STATE_REFUSED) == true) problem = CameraProblem.Refused

        setContent {
            AppTheme {
                QrScannerLayout(
                    problem = problem,
                    onBack = { finish() },
                    onOpenSettings = { openAppSettings() }
                ) {
                    CameraPreview { preview ->
                        previewView = preview
                        // A new view after the refused page: the camera starts on it again.
                        cameraStarted = false
                        maybeStartCamera()
                    }
                }
            }
        }

        when {
            !packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) -> problem = CameraProblem.Unusable
            cameraAllowed() -> {
                hasCameraPermission = true
                problem = null
                maybeStartCamera()
            }
            problem == null -> requestCameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    private fun maybeStartCamera() {
        if (!hasCameraPermission || previewView == null || cameraStarted) return
        startCamera()
    }

    private fun startCamera() {
        val previewView = previewView ?: return
        cameraStarted = true
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)

        cameraProviderFuture.addListener(
            {
                val provider = runCatching { cameraProviderFuture.get() }
                    .getOrElse {
                        cameraStarted = false
                        problem = CameraProblem.Unusable
                        return@addListener
                    }
                cameraProvider = provider

                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                    .also { imageAnalysis ->
                        imageAnalysis.setAnalyzer(cameraExecutor) { imageProxy ->
                            analyzeImage(imageProxy)
                        }
                    }

                runCatching {
                    provider.unbindAll()
                    provider.bindToLifecycle(
                        this,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        analysis
                    )
                }.onFailure {
                    cameraStarted = false
                    problem = CameraProblem.Unusable
                }
            },
            ContextCompat.getMainExecutor(this)
        )
    }

    private fun analyzeImage(imageProxy: ImageProxy) {
        try {
            if (handled.get()) return

            val rawValue = runCatching {
                decodeQr(imageProxy.toLuminanceSource())
            }.getOrNull()

            if (rawValue != null && handled.compareAndSet(false, true)) {
                setResult(
                    Activity.RESULT_OK,
                    Intent().putExtra(EXTRA_QR_TEXT, rawValue)
                )
                finish()
            }
        } finally {
            imageProxy.close()
        }
    }

    private fun decodeQr(source: LuminanceSource): String? {
        var current = source
        repeat(QR_ROTATION_ATTEMPTS) { attempt ->
            val decoded = runCatching {
                qrReader.decodeWithState(BinaryBitmap(HybridBinarizer(current)))
                    .text
                    .trim()
                    .takeIf { it.isNotBlank() }
            }.getOrElse { error ->
                if (error is NotFoundException) null else null
            }
            qrReader.reset()
            if (decoded != null) return decoded

            if (attempt < QR_ROTATION_ATTEMPTS - 1 && current.isRotateSupported) {
                current = current.rotateCounterClockwise()
            }
        }
        return null
    }

    private fun ImageProxy.toLuminanceSource(): PlanarYUVLuminanceSource {
        val yPlane = planes.first()
        val luminance = yPlane.buffer.copyLuminance(
            width = width,
            height = height,
            rowStride = yPlane.rowStride,
            pixelStride = yPlane.pixelStride
        )

        return PlanarYUVLuminanceSource(
            luminance,
            width,
            height,
            0,
            0,
            width,
            height,
            false
        )
    }

    private fun ByteBuffer.copyLuminance(
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int
    ): ByteArray {
        val output = ByteArray(width * height)

        if (pixelStride == 1 && rowStride == width) {
            val duplicate = duplicate()
            duplicate.rewind()
            duplicate.get(output, 0, output.size)
            return output
        }

        for (y in 0 until height) {
            val rowOffset = y * rowStride
            val outputOffset = y * width
            for (x in 0 until width) {
                output[outputOffset + x] = get(rowOffset + x * pixelStride)
            }
        }

        return output
    }

    override fun onDestroy() {
        cameraProvider?.unbindAll()
        previewView = null
        if (::cameraExecutor.isInitialized) {
            cameraExecutor.shutdown()
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_QR_TEXT = "org.proofkit.app.QR_TEXT"
        private const val QR_ROTATION_ATTEMPTS = 4
        private const val STATE_REFUSED = "camera_refused"
    }
}

@Composable
private fun CameraPreview(onPreviewReady: (PreviewView) -> Unit) {
    AndroidView(
        factory = { context ->
            PreviewView(context).apply {
                scaleType = PreviewView.ScaleType.FILL_CENTER
                implementationMode = PreviewView.ImplementationMode.PERFORMANCE
                onPreviewReady(this)
            }
        },
        modifier = Modifier.fillMaxSize()
    )
}
