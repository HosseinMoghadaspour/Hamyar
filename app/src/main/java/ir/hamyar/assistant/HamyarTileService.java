package ir.hamyar.assistant;

import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/**
 * Quick Settings tile: one tap toggles the «همیار» wake-word listener on/off.
 * If no voice model has been enrolled yet, tapping opens the enrollment screen.
 */
public class HamyarTileService extends TileService {

    @Override
    public void onStartListening() {
        super.onStartListening();
        updateTile();
    }

    @Override
    public void onClick() {
        super.onClick();
        try {
            AppPrefs prefs = AppPrefs.get(this);
            if (prefs.isWakeEnabled()) {
                prefs.setWakeEnabled(false);
                WakeWordService.stop(this);
            } else if (WakeModelStore.exists(this)) {
                prefs.setWakeEnabled(true);
                WakeWordService.start(this);
            } else {
                Intent i = new Intent(this, VoiceSetupActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    startActivityAndCollapse(i);
                } catch (Exception e) {
                    startActivity(i);
                }
            }
        } catch (Exception ignored) {
        }
        updateTile();
    }

    private void updateTile() {
        try {
            Tile tile = getQsTile();
            if (tile == null) {
                return;
            }
            AppPrefs prefs = AppPrefs.get(this);
            boolean on = prefs.isWakeEnabled() && WakeWordService.isRunning();
            tile.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
            if (Build.VERSION.SDK_INT >= 29) {
                tile.setSubtitle(getString(on ? R.string.tile_subtitle_on : R.string.tile_subtitle_off));
            }
            if (Build.VERSION.SDK_INT >= 29) {
                tile.setLabel(getString(R.string.tile_label));
            }
            tile.updateTile();
        } catch (Exception ignored) {
        }
    }
}
