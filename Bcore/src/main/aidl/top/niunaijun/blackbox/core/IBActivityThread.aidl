// IBActivityThread.aidl
package top.niunaijun.blackbox.core;

// Declare any non-default types here with import statements

import android.os.IBinder;
import android.content.ComponentName;
import android.content.Intent;
import java.util.List;
import android.content.pm.ResolveInfo;
import android.content.pm.ActivityInfo;
import top.niunaijun.blackbox.entity.am.ReceiverData;

interface IBActivityThread {
    IBinder getActivityThread();
    void bindApplication();
    void restartJobService(String selfId);
    IBinder acquireContentProviderClient(in ProviderInfo providerInfo);

    IBinder peekService(in Intent intent);
    void stopService(in Intent componentName);

    void finishActivity(IBinder token);
    void handleNewIntent(IBinder token, in Intent intent);
    // 1.3.2: synthesized activity-result delivery (RESULT_CANCELED for
    // for-result starts that could not launch virtual-side).
    void deliverActivityResult(IBinder token, String resultWho, int requestCode, int resultCode, in Intent data);

    void scheduleReceiver(in ReceiverData data);
}
