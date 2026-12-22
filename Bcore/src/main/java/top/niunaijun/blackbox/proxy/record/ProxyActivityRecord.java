package top.niunaijun.blackbox.proxy.record;

import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.os.IBinder;

import top.niunaijun.blackbox.utils.DiagLog;
import top.niunaijun.blackbox.utils.Slog;
import top.niunaijun.blackbox.utils.compat.BundleCompat;


public class ProxyActivityRecord {
    /** Target Intent token (primary channel, see {@link PendingTargetIntents}). */
    public static final String KEY_TARGET_TOKEN = "_B_|_target_token_";
    /** Target Intent body (fallback channel, only when the stash is unavailable). */
    public static final String KEY_TARGET = "_B_|_target_";

    public int mUserId;
    public ActivityInfo mActivityInfo;
    public Intent mTarget;
    public IBinder mActivityRecord;

    public ProxyActivityRecord(int userId, ActivityInfo activityInfo, Intent target, IBinder activityRecord) {
        mUserId = userId;
        mActivityInfo = activityInfo;
        mTarget = target;
        mActivityRecord = activityRecord;
    }

    public static void saveStub(Intent shadow, Intent target, ActivityInfo activityInfo, IBinder activityRecord, int userId) {
        shadow.putExtra("_B_|_user_id_", userId);
        shadow.putExtra("_B_|_activity_info_", activityInfo);
        // DevxyzClone 1.2.1: REVERTED to the proven pre-1.2.0 Parcelable
        // channel. The 1.2.0 token-primary delivery (ZiTanIOI 5e3fe85)
        // broke guest launches on the Honor verdict ("lahat ayaw",
        // 2026-12-23) — every clone failed, Muse included. The stash
        // endpoints (PendingTargetIntents + AIDL) stay dormant; the
        // launch path is byte-for-byte the 1.1.8 behavior again.
        shadow.putExtra(KEY_TARGET, target);
        BundleCompat.putBinder(shadow, "_B_|_activity_record_v_", activityRecord);
    }

    public static ProxyActivityRecord create(Intent intent) {
        int userId = intent.getIntExtra("_B_|_user_id_", 0);
        ActivityInfo activityInfo = intent.getParcelableExtra("_B_|_activity_info_");
        Intent target = intent.getParcelableExtra(KEY_TARGET);
        IBinder activityRecord = BundleCompat.getBinder(intent, "_B_|_activity_record_v_");
        return new ProxyActivityRecord(userId, activityInfo, target, activityRecord);
    }
}
