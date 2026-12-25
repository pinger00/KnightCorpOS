package ai.flow.android.can;

import android.app.Activity;
import android.os.Bundle;

/**
 * Target of USB_DEVICE_ATTACHED for the panda (PrexPilot 1.19). Its only job is that Android offers «use by default
 * for this device»: once accepted, the app keeps USB permission for the panda across reconnections, so a loose
 * cable during a long trip does not wait for a tap. Shows nothing and closes; PandaRecorder polls for the device.
 */
public final class UsbAttachActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        finish();
    }
}
