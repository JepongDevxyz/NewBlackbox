package top.niunaijun.blackbox.proxy;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Bundle;

import androidx.annotation.Nullable;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.proxy.record.ProxyPendingRecord;
import top.niunaijun.blackbox.utils.IntentSanitizer;
import top.niunaijun.blackbox.utils.Slog;


public class ProxyPendingActivity extends Activity {
    public static final String TAG = "ProxyPendingActivity";

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        finish();
        ProxyPendingRecord pendingActivityRecord = ProxyPendingRecord.create(getIntent());
        Slog.d(TAG, "ProxyPendingActivity: " + pendingActivityRecord);
        if (pendingActivityRecord.mTarget == null)
            return;
        pendingActivityRecord.mTarget.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        pendingActivityRecord.mTarget.setExtrasClassLoader(BlackBoxCore.getApplication().getClassLoader());
        IntentSanitizer.restoreSanitizedClassExtras(pendingActivityRecord.mTarget, BActivityThread.getApplication().getClassLoader());
        Intent target = pendingActivityRecord.mTarget;
        if (isUnavailableGuestMarketLink(target)) {
            Slog.w(TAG, "Skipped a market link because its store app is not installed in guest "
                    + BActivityThread.getAppPackageName());
            return;
        }
        try {
            startActivity(target);
        } catch (ActivityNotFoundException | SecurityException e) {
            Slog.w(TAG, "Could not deliver guest PendingIntent target; returning to guest app", e);
        }
    }

    private boolean isUnavailableGuestMarketLink(Intent intent) {
        Uri data = intent.getData();
        if (data == null || !"market".equalsIgnoreCase(data.getScheme())) {
            return false;
        }
        ResolveInfo guestHandler = BlackBoxCore.getBPackageManager().resolveActivity(
                intent,
                0,
                intent.resolveTypeIfNeeded(getContentResolver()),
                BActivityThread.getUserId());
        return guestHandler == null;
    }

    public static class P0 extends ProxyPendingActivity {

    }

    public static class P1 extends ProxyPendingActivity {

    }

    public static class P2 extends ProxyPendingActivity {

    }

    public static class P3 extends ProxyPendingActivity {

    }

    public static class P4 extends ProxyPendingActivity {

    }

    public static class P5 extends ProxyPendingActivity {

    }

    public static class P6 extends ProxyPendingActivity {

    }

    public static class P7 extends ProxyPendingActivity {

    }

    public static class P8 extends ProxyPendingActivity {

    }

    public static class P9 extends ProxyPendingActivity {

    }

    public static class P10 extends ProxyPendingActivity {

    }

    public static class P11 extends ProxyPendingActivity {

    }

    public static class P12 extends ProxyPendingActivity {

    }

    public static class P13 extends ProxyPendingActivity {

    }

    public static class P14 extends ProxyPendingActivity {

    }

    public static class P15 extends ProxyPendingActivity {

    }

    public static class P16 extends ProxyPendingActivity {

    }

    public static class P17 extends ProxyPendingActivity {

    }

    public static class P18 extends ProxyPendingActivity {

    }

    public static class P19 extends ProxyPendingActivity {

    }

    public static class P20 extends ProxyPendingActivity {

    }

    public static class P21 extends ProxyPendingActivity {

    }

    public static class P22 extends ProxyPendingActivity {

    }

    public static class P23 extends ProxyPendingActivity {

    }

    public static class P24 extends ProxyPendingActivity {

    }

    public static class P25 extends ProxyPendingActivity {

    }

    public static class P26 extends ProxyPendingActivity {

    }

    public static class P27 extends ProxyPendingActivity {

    }

    public static class P28 extends ProxyPendingActivity {

    }

    public static class P29 extends ProxyPendingActivity {

    }

    public static class P30 extends ProxyPendingActivity {

    }

    public static class P31 extends ProxyPendingActivity {

    }

    public static class P32 extends ProxyPendingActivity {

    }

    public static class P33 extends ProxyPendingActivity {

    }

    public static class P34 extends ProxyPendingActivity {

    }

    public static class P35 extends ProxyPendingActivity {

    }

    public static class P36 extends ProxyPendingActivity {

    }

    public static class P37 extends ProxyPendingActivity {

    }

    public static class P38 extends ProxyPendingActivity {

    }

    public static class P39 extends ProxyPendingActivity {

    }

    public static class P40 extends ProxyPendingActivity {

    }

    public static class P41 extends ProxyPendingActivity {

    }

    public static class P42 extends ProxyPendingActivity {

    }

    public static class P43 extends ProxyPendingActivity {

    }

    public static class P44 extends ProxyPendingActivity {

    }

    public static class P45 extends ProxyPendingActivity {

    }

    public static class P46 extends ProxyPendingActivity {

    }

    public static class P47 extends ProxyPendingActivity {

    }

    public static class P48 extends ProxyPendingActivity {

    }

    public static class P49 extends ProxyPendingActivity {

    }
    public static class P50 extends ProxyPendingActivity {
    }
    public static class P51 extends ProxyPendingActivity {
    }
    public static class P52 extends ProxyPendingActivity {
    }
    public static class P53 extends ProxyPendingActivity {
    }
    public static class P54 extends ProxyPendingActivity {
    }
    public static class P55 extends ProxyPendingActivity {
    }
    public static class P56 extends ProxyPendingActivity {
    }
    public static class P57 extends ProxyPendingActivity {
    }
    public static class P58 extends ProxyPendingActivity {
    }
    public static class P59 extends ProxyPendingActivity {
    }
    public static class P60 extends ProxyPendingActivity {
    }
    public static class P61 extends ProxyPendingActivity {
    }
    public static class P62 extends ProxyPendingActivity {
    }
    public static class P63 extends ProxyPendingActivity {
    }
    public static class P64 extends ProxyPendingActivity {
    }
    public static class P65 extends ProxyPendingActivity {
    }
    public static class P66 extends ProxyPendingActivity {
    }
    public static class P67 extends ProxyPendingActivity {
    }
    public static class P68 extends ProxyPendingActivity {
    }
    public static class P69 extends ProxyPendingActivity {
    }
    public static class P70 extends ProxyPendingActivity {
    }
    public static class P71 extends ProxyPendingActivity {
    }
    public static class P72 extends ProxyPendingActivity {
    }
    public static class P73 extends ProxyPendingActivity {
    }
    public static class P74 extends ProxyPendingActivity {
    }
    public static class P75 extends ProxyPendingActivity {
    }
    public static class P76 extends ProxyPendingActivity {
    }
    public static class P77 extends ProxyPendingActivity {
    }
    public static class P78 extends ProxyPendingActivity {
    }
    public static class P79 extends ProxyPendingActivity {
    }
    public static class P80 extends ProxyPendingActivity {
    }
    public static class P81 extends ProxyPendingActivity {
    }
    public static class P82 extends ProxyPendingActivity {
    }
    public static class P83 extends ProxyPendingActivity {
    }
    public static class P84 extends ProxyPendingActivity {
    }
    public static class P85 extends ProxyPendingActivity {
    }
    public static class P86 extends ProxyPendingActivity {
    }
    public static class P87 extends ProxyPendingActivity {
    }
    public static class P88 extends ProxyPendingActivity {
    }
    public static class P89 extends ProxyPendingActivity {
    }
    public static class P90 extends ProxyPendingActivity {
    }
    public static class P91 extends ProxyPendingActivity {
    }
    public static class P92 extends ProxyPendingActivity {
    }
    public static class P93 extends ProxyPendingActivity {
    }
    public static class P94 extends ProxyPendingActivity {
    }
    public static class P95 extends ProxyPendingActivity {
    }
    public static class P96 extends ProxyPendingActivity {
    }
    public static class P97 extends ProxyPendingActivity {
    }
    public static class P98 extends ProxyPendingActivity {
    }
    public static class P99 extends ProxyPendingActivity {
    }
}
