package fr.ivision.v3

import android.Manifest.permission.*
import android.app.*
import android.bluetooth.BluetoothDevice
import android.content.*
import android.provider.Settings

class ButtonReceiver : BroadcastReceiver() {
    companion object { internal var visible = false }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != BluetoothDevice.ACTION_ACL_CONNECTED || visible ||
            !context.getSharedPreferences("v3", Context.MODE_PRIVATE).getBoolean("auto1818", true) ||
            context.checkSelfPermission(BLUETOOTH_CONNECT) != 0) return
        val device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
        val matches = runCatching {
            device.bondState == BluetoothDevice.BOND_BONDED &&
                device.name?.trim().equals("BT1818", ignoreCase = true)
        }.getOrDefault(false)
        if (!matches) return
        val open = Intent(context, MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (Settings.canDrawOverlays(context) && runCatching { context.startActivity(open) }.isSuccess) return
        if (context.checkSelfPermission(POST_NOTIFICATIONS) != 0) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("button", "Bouton Bluetooth", NotificationManager.IMPORTANCE_DEFAULT))
        val tap = PendingIntent.getActivity(context, 1818, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        manager.notify(1818, Notification.Builder(context, "button")
            .setSmallIcon(R.drawable.glasses).setContentTitle("BT1818 connecté")
            .setContentText("Toucher pour ouvrir IVision").setContentIntent(tap)
            .setAutoCancel(true).setTimeoutAfter(60000).build())
    }
}
