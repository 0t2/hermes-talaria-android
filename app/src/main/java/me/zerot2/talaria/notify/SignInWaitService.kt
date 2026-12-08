package me.zerot2.talaria.notify

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import me.zerot2.talaria.R

/**
 * Keeps the app running while the user signs in in a browser.
 *
 * The browser hands the result to a listener inside the app (see `auth/BrowserSignIn`). With the
 * browser in front the app is in the background, and after some seconds Android freezes
 * background apps: the browser's request would then hang unanswered until the user came back.
 * A foreground service is what exempts the app from that. It does nothing else.
 */
class SignInWaitService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = NotificationCompat.Builder(this, ChatNotifications.CHANNEL_WATCHING)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notify_signing_in))
            .setOngoing(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        } catch (_: IllegalStateException) {
            // Refused, as starting it can be: the sign-in still works when the user is quick, or comes back to the app.
        }
        // Stopping before startForeground ran would crash the app, so a stop that came early
        // waits for this point.
        if (wanted) running = this else stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (running === this) running = null
        super.onDestroy()
    }

    /** Android's limit for this kind of service was reached; the sign-in wait has long given up by then. */
    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

    companion object {
        private const val NOTIFICATION_ID = 2

        // Both are touched only on the main thread.
        private var wanted = false
        private var running: SignInWaitService? = null

        /** Call while the app is on screen, just before the browser opens. */
        fun start(context: Context) {
            wanted = true
            try {
                ContextCompat.startForegroundService(context, Intent(context, SignInWaitService::class.java))
            } catch (_: IllegalStateException) {
                // Refused: the sign-in still works when the user is quick, or comes back to the app.
            }
        }

        /** Call on the main thread. */
        @Suppress("UNUSED_PARAMETER")
        fun stop(context: Context) {
            wanted = false
            running?.stopSelf()
            running = null
        }
    }
}
