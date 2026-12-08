package org.flowseal.tgwsproxy

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class AutoStopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        ProxyService.requestStop(context, fromTimer = intent?.getBooleanExtra("auto_stop", false) == true)
    }
}
