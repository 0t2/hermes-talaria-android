package me.zerot2.talaria.ui.signin

import android.content.Context
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/** Reads a QR code with the camera and hands back its text. One method, so that what does the scanning can be replaced. */
interface CodeScanner {
    /** False where there is nothing to scan with: the button is then not shown, and pasting a link still works. */
    val available: Boolean

    /** The text of the code the user pointed at, or null when they gave up or it could not be read. */
    suspend fun scan(): String?
}

/**
 * Google's code scanner, which is part of Google Play services. It draws the camera screen
 * itself and gives the app only the text: the app asks for no camera permission and sees no picture.
 */
class GoogleCodeScanner(private val context: Context) : CodeScanner {
    override val available: Boolean
        get() = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS

    override suspend fun scan(): String? = suspendCancellableCoroutine { waiting ->
        val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
        GmsBarcodeScanning.getClient(context, options).startScan()
            .addOnSuccessListener { code -> if (waiting.isActive) waiting.resume(code.rawValue) }
            .addOnCanceledListener { if (waiting.isActive) waiting.resume(null) }
            // The scanner could not start (its module is still being fetched, no camera): nothing was read.
            .addOnFailureListener { if (waiting.isActive) waiting.resume(null) }
    }
}
