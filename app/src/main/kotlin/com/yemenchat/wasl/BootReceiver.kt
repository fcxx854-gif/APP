package com.yemenchat.wasl

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (WaslPrefs.isBgNotifEnabled(context) && WaslPrefs.getUid(context).isNotBlank()) {
            WaslBackgroundService.syncServiceState(context)
            WaslKeepAliveWorker.schedule(context)
        }
    }
}
