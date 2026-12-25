package ai.flow.android.auto;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Starts the auto-start watcher when the phone boots and after each PrexPilot update. */
public class AutoStartReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        AutoStartService.start(context);
    }
}
