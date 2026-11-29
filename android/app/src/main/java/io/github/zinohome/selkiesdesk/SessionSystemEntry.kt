package io.github.zinohome.selkiesdesk

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

internal const val RETURN_TO_SESSION = "io.github.zinohome.selkiesdesk.RETURN_TO_SESSION"
private const val DISCONNECT_SESSION = "io.github.zinohome.selkiesdesk.DISCONNECT_SESSION"
private const val SESSION_CHANNEL = "remote-session"
private const val SESSION_NOTIFICATION = 1

@Composable
internal fun sessionNotification(
    connection: Connection?,
    status: String,
    disconnect: () -> Unit
): () -> Unit {
    val context = LocalContext.current
    val manager = remember { context.getSystemService(NotificationManager::class.java) }
    val disconnectLabel = deskString("断开")
    val channelLabel = deskString("远程会话")
    val currentDisconnect = rememberUpdatedState(disconnect)
    val currentConnection = rememberUpdatedState(connection)
    val currentStatus = rememberUpdatedState(status)
    val publish: () -> Unit = {
        val session = currentConnection.value
        if (session == null) {
            manager.cancel(SESSION_NOTIFICATION)
        } else if (manager.areNotificationsEnabled() && ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ).let { Build.VERSION.SDK_INT < 33 || it == PackageManager.PERMISSION_GRANTED }
        ) {
            val resume = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java).setAction(RETURN_TO_SESSION)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val close = PendingIntent.getBroadcast(
                context, 0, Intent(DISCONNECT_SESSION).setPackage(context.packageName),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            manager.notify(
                SESSION_NOTIFICATION,
                NotificationCompat.Builder(context, SESSION_CHANNEL)
                    .setSmallIcon(R.drawable.ic_monitor)
                    .setContentTitle(session.name)
                    .setContentText(currentStatus.value)
                    .setContentIntent(resume)
                    .addAction(R.drawable.ic_disconnect, disconnectLabel, close)
                    .setOnlyAlertOnce(true)
                    .setOngoing(true)
                    .build()
            )
        }
    }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { publish() }
    DisposableEffect(context) {
        manager.createNotificationChannel(NotificationChannel(SESSION_CHANNEL, channelLabel, NotificationManager.IMPORTANCE_LOW))
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == DISCONNECT_SESSION) currentDisconnect.value()
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(DISCONNECT_SESSION), ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose {
            context.unregisterReceiver(receiver)
            manager.cancel(SESSION_NOTIFICATION)
        }
    }
    SideEffect(publish)
    return {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            request.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else if (!manager.areNotificationsEnabled()) {
            context.startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName))
        } else {
            publish()
        }
    }
}
