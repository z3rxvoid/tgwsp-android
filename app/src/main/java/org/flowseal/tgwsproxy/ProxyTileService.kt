package org.flowseal.tgwsproxy

import android.content.Intent
import android.content.SharedPreferences
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat

class ProxyTileService : TileService() {
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == Prefs.RUNNING || key == Prefs.STARTING) updateTile()
    }

    override fun onStartListening() {
        super.onStartListening()
        Prefs.defaults(this).registerOnSharedPreferenceChangeListener(listener)
        updateTile()
    }

    override fun onStopListening() {
        Prefs.defaults(this).unregisterOnSharedPreferenceChangeListener(listener)
        super.onStopListening()
    }

    override fun onDestroy() {
        Prefs.defaults(this).unregisterOnSharedPreferenceChangeListener(listener)
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        val active = Prefs.boolean(this, Prefs.RUNNING, false) ||
            Prefs.boolean(this, Prefs.STARTING, false)
        val intent = Intent(this, ProxyService::class.java)
        if (active) {
            ProxyService.requestStop(this)
            return
        }
        try {
            ContextCompat.startForegroundService(this, intent.setAction(ProxyService.ACTION_START))
        } catch (error: IllegalStateException) {
            android.util.Log.w("TGWSP", "Proxy start from Quick Settings was blocked", error)
            android.widget.Toast.makeText(this, "Открой TGWSP, чтобы запустить прокси.", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateTile() {
        val tile = qsTile ?: return
        val running = Prefs.boolean(this, Prefs.RUNNING, false)
        val starting = Prefs.boolean(this, Prefs.STARTING, false)
        tile.state = if (running || starting) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            tile.subtitle = when {
                running -> "Включён"
                starting -> "Запускается"
                else -> "Выключен"
            }
        }
        tile.updateTile()
    }
}
