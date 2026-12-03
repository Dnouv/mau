package dev.mau.assistant.ui

import dev.mau.assistant.core.Brand

import android.app.PendingIntent
import android.content.Intent
import android.service.quicksettings.TileService

/** Quick Settings tile "Ask Mau": opens Mau straight into listening mode. */
class AskTileService : TileService() {
    override fun onClick() {
        val i = Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_LISTEN).putExtra(MainActivity.EXTRA_TOKEN, MainActivity.LISTEN_TOKEN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivityAndCollapse(PendingIntent.getActivity(this, 7, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
    }
}
