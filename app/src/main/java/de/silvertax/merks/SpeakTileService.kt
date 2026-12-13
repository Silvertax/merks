package de.silvertax.merks

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi

/**
 * The "Speak" tile in the quick settings: from anywhere, straight to speaking, without opening the app first.
 * On a locked phone it asks to unlock, then starts.
 */
class SpeakTileService : TileService() {

    override fun onStartListening() {
        val tile = qsTile ?: return
        tile.state = Tile.STATE_INACTIVE
        // Which app it belongs to: underneath where there is room, otherwise in the name.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.label = getString(R.string.speak)
            tile.subtitle = getString(R.string.app_name)
        } else {
            tile.label = getString(R.string.tile_speak_long)
        }
        tile.updateTile()
    }

    override fun onClick() {
        if (isLocked) unlockAndRun { start() } else start()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun start() {
        val intent = intent(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(
                PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
            )
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        /** Where the tile leads: speaking, in a task of its own as from the widget. */
        fun intent(ctx: Context): Intent = Intent(ctx, RecordActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)

        /** Whether the phone can be asked to add the tile, instead of explaining how. */
        fun canRequest() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

        /** Asks the phone to add the tile; [done] gets whether it is there now, or null when that is unknown. */
        @RequiresApi(Build.VERSION_CODES.TIRAMISU)
        fun request(ctx: Context, done: (Result) -> Unit) {
            val bar = ctx.getSystemService(StatusBarManager::class.java)
            if (bar == null) {
                done(Result.FAILED)
                return
            }
            bar.requestAddTileService(
                ComponentName(ctx, SpeakTileService::class.java),
                ctx.getString(R.string.speak),
                Icon.createWithResource(ctx, R.drawable.ic_mic),
                ctx.mainExecutor,
            ) { code ->
                done(
                    when (code) {
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> Result.ADDED
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> Result.ALREADY
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> Result.DECLINED
                        else -> Result.FAILED
                    },
                )
            }
        }
    }

    enum class Result { ADDED, ALREADY, DECLINED, FAILED }
}
