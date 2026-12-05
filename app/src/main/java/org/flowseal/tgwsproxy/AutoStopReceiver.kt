package org.flowseal.tgwsproxy

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class AutoStopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = if (intent?.getBooleanExtra("auto_stop", false) == true) {
            ProxyService.ACTION_AUTO_STOP
        } else {
            ProxyService.ACTION_STOP
        }
        context.startService(Intent(context, ProxyService::class.java).setAction(action))
    }
}
