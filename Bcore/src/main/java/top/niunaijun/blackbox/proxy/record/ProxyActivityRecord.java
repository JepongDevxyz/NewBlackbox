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
        // DevxyzClone 1.2.0 (ZiTanIOI 5e3fe85): primary channel is the token;
        // the Intent body stays on the container binder so system_server never
        // recursively unpacks guest Parcelables out of the proxy Intent.
        String token = PendingTargetIntents.stash(target);
        if (token != null) {
            shadow.putExtra(KEY_TARGET_TOKEN, token);
        } else {
            // Fallback: stash unavailable (rare) - old Parcelable channel.
            // Guest Parcelables may be lost in transit, but the launch
            // still happens, exactly as pre-1.2.0.
            DiagLog.log("pendingTarget stash null, Parcelable fallback cmp="
                    + (target == null ? null : target.getComponent()));
            shadow.putExtra(KEY_TARGET, target);
        }
        BundleCompat.putBinder(shadow, "_B_|_activity_record_v_", activityRecord);
    }

    public static ProxyActivityRecord create(Intent intent) {
        int userId = intent.getIntExtra("_B_|_user_id_", 0);
        ActivityInfo activityInfo = intent.getParcelableExtra("_B_|_activity_info_");
        String token = intent.getStringExtra(KEY_TARGET_TOKEN);
        Intent target = PendingTargetIntents.retrieve(token);
        boolean stashHit = target != null;
        if (target == null) {
            target = intent.getParcelableExtra(KEY_TARGET);
        }
        Slog.d("ProxyActivityRecord", "create: stashHit=" + stashHit
                + " target=" + (target == null ? null : target.getComponent()));
        if (token != null && !stashHit) {
            DiagLog.log("pendingTarget retrieve MISS (expired/evicted) fallbackUsed="
                    + (target != null));
        }
        IBinder activityRecord = BundleCompat.getBinder(intent, "_B_|_activity_record_v_");
        return new ProxyActivityRecord(userId, activityInfo, target, activityRecord);
    }
}
