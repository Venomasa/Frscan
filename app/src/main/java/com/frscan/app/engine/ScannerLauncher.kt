package com.frscan.app.engine

import android.app.Activity
import android.content.IntentSender
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning

object ScannerLauncher {

    fun launchMlKitScanner(
        activity: Activity,
        pageLimit: Int = 50,
        galleryImportAllowed: Boolean = true,
        onIntentReady: (IntentSender) -> Unit,
        onUnavailable: (Throwable) -> Unit
    ) {
        val options = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(galleryImportAllowed)
            .setPageLimit(pageLimit.coerceAtLeast(1))
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()

        val scanner = GmsDocumentScanning.getClient(options)
        scanner.getStartScanIntent(activity)
            .addOnSuccessListener(activity) { intentSender ->
                onIntentReady(intentSender)
            }
            .addOnFailureListener(activity) { error ->
                onUnavailable(error)
            }
    }
}
