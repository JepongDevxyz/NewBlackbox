package top.niunaijun.blackbox.core.system.am;

import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Looper;
import android.os.Message;
import android.os.RemoteException;
import android.util.Log;

import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import black.android.app.BRActivityManagerNative;
import black.android.app.BRIActivityManager;
import black.com.android.internal.BRRstyleable;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.core.system.BProcessManagerService;
import top.niunaijun.blackbox.core.system.ProcessRecord;
import top.niunaijun.blackbox.core.system.pm.BPackageManagerService;
import top.niunaijun.blackbox.core.system.pm.PackageManagerCompat;
import top.niunaijun.blackbox.proxy.ProxyActivity;
import top.niunaijun.blackbox.proxy.ProxyManifest;
import top.niunaijun.blackbox.proxy.record.ProxyActivityRecord;
import top.niunaijun.blackbox.utils.ComponentUtils;
import top.niunaijun.blackbox.utils.DiagLog;
import top.niunaijun.blackbox.utils.IntentSanitizer;
import top.niunaijun.blackbox.utils.Slog;
import top.niunaijun.blackbox.utils.compat.ActivityManagerCompat;

import static android.content.pm.PackageManager.GET_ACTIVITIES;


@SuppressWarnings({"deprecation", "unchecked"})
public class ActivityStack {
    public static final String TAG = "ActivityStack";

    private final ActivityManager mAms;
    private final Map<Integer, TaskRecord> mTasks = new LinkedHashMap<>();
    private final Set<ActivityRecord> mLaunchingActivities = new HashSet<>();

    public static final int LAUNCH_TIME_OUT = 0;
    // Sentinel: real AMS call threw; launch may or may not have happened.
    private static final int LAUNCH_OUTCOME_UNKNOWN = Integer.MIN_VALUE;
    private final Handler mHandler = new Handler(Looper.getMainLooper()) {
        @Override
        public void handleMessage(Message msg) {
            switch (msg.what) {
                case LAUNCH_TIME_OUT:
                    ActivityRecord record = (ActivityRecord) msg.obj;
                    if (record != null) {
                        synchronized (mLaunchingActivities) {
                            mLaunchingActivities.remove(record);
                        }
                    }
                    break;
                default:
                    break;
            }
        }
    };

    public ActivityStack() {
        mAms = (ActivityManager) BlackBoxCore.getContext().getSystemService(Context.ACTIVITY_SERVICE);
    }

    public boolean containsFlag(Intent intent, int flag) {
        return (intent.getFlags() & flag) != 0;
    }

    public int startActivitiesLocked(int userId, Intent[] intents, String[] resolvedTypes, IBinder resultTo, Bundle options) {
        if (intents == null) {
            throw new NullPointerException("intents is null");
        }
        if (resolvedTypes == null) {
            throw new NullPointerException("resolvedTypes is null");
        }
        if (intents.length != resolvedTypes.length) {
            throw new IllegalArgumentException("intents are length different than resolvedTypes");
        }
        int result = 0;
        for (int i = 0; i < intents.length; i++) {
            result = startActivityLocked(userId, intents[i], resolvedTypes[i], resultTo, null, -1, 0, options);
            if (result < 0) {
                return result;
            }
        }
        return result;
    }

    public int startActivityLocked(int userId, Intent intent, String resolvedType, IBinder resultTo, String resultWho, int requestCode, int flags, Bundle options) {
        synchronized (mTasks) {
            synchronizeTasks();
        }

        ResolveInfo resolveInfo = BPackageManagerService.get().resolveActivity(intent, GET_ACTIVITIES, resolvedType, userId);
        if (resolveInfo == null) {
            ResolveInfo disabledUntilUsed = BPackageManagerService.get().resolveActivity(
                    intent, GET_ACTIVITIES | PackageManager.MATCH_DISABLED_UNTIL_USED_COMPONENTS,
                    resolvedType, userId);
            if (disabledUntilUsed != null && disabledUntilUsed.activityInfo != null) {
                String packageName = disabledUntilUsed.activityInfo.packageName;
                if (BPackageManagerService.get().getApplicationEnabledSetting(packageName, userId)
                        == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED) {
                    BPackageManagerService.get().setApplicationEnabledSetting(
                            packageName, PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                            PackageManager.DONT_KILL_APP, userId);
                    resolveInfo = BPackageManagerService.get().resolveActivity(
                            intent, GET_ACTIVITIES, resolvedType, userId);
                }
            }
        }
        if (resolveInfo == null || resolveInfo.activityInfo == null) {
            // DevxyzClone 1.1.6 (STUDY-WEB-ROUTE): make the drop loud.
            // This exit had no DiagLog line, and most callers never see
            // the return value (BActivityManagerService.startActivity is
            // void; only startActivityWithResult/startActivityAms surface
            // it), so e.g. an OAuth deliver() just closes and nothing
            // happens. NO behavior change: the drop still aborts the
            // start, and base49's -1 is kept (1.2.1 returned 0; here -1
            // is the launch-failure signal startActivityWithResult and
            // startActivitiesLocked rely on). Log the data URI's scheme
            // only, never the full data string - OAuth redirect URIs
            // carry access tokens in the fragment. (No caller package is
            // in scope at this point; resultWho is the closest caller
            // identity the method has.)
            DiagLog.log("startActivityLocked DROP resolve-null userId=" + userId
                    + " act=" + intent.getAction()
                    + " cmp=" + intent.getComponent()
                    + " scheme=" + (intent.getData() != null ? intent.getData().getScheme() : null)
                    + " requestCode=" + requestCode
                    + " resultWho=" + resultWho);
            // DevxyzClone 1.3.2: a for-result start that resolves to
            // nothing must still ANSWER the caller. The guest was told
            // the launch succeeded (the AM hook returns 0), so silence
            // here hangs the login SDK forever; RESULT_CANCELED is the
            // signal that makes it fall back (web dialog / error UI).
            if (requestCode >= 0) {
                deliverResultCanceled(userId, resultTo, resultWho, requestCode,
                        "resolve-null");
            }
            return -1;
        }
        Log.d(TAG, "startActivityLocked : " + resolveInfo.activityInfo);
        ActivityInfo activityInfo = resolveInfo.activityInfo;

        ActivityRecord sourceRecord = findActivityRecordByToken(userId, resultTo);
        // DevxyzClone 1.3.4: keep the caller's original token before
        // nulling. The UNKNOWN-CALLER paths below need it to synthesize
        // RESULT_CANCELED back to the caller (deliverResultCanceled also
        // searches other users' tasks by token identity); nulling first
        // threw away the only handle on the caller.
        IBinder originalResultTo = resultTo;
        if (sourceRecord == null) {
            resultTo = null;
        }
        TaskRecord sourceTask = null;
        if (sourceRecord != null) {
            sourceTask = sourceRecord.task;
        }

        String taskAffinity = ComponentUtils.getTaskAffinity(activityInfo);

        int launchModeFlags = 0;
        boolean singleTop = containsFlag(intent, Intent.FLAG_ACTIVITY_SINGLE_TOP) || activityInfo.launchMode == ActivityInfo.LAUNCH_SINGLE_TOP;
        boolean newTask = containsFlag(intent, Intent.FLAG_ACTIVITY_NEW_TASK);
        boolean clearTop = containsFlag(intent, Intent.FLAG_ACTIVITY_CLEAR_TOP);
        boolean clearTask = containsFlag(intent, Intent.FLAG_ACTIVITY_CLEAR_TASK);

        TaskRecord taskRecord = null;
        switch (activityInfo.launchMode) {
            case ActivityInfo.LAUNCH_SINGLE_TOP:
            case ActivityInfo.LAUNCH_MULTIPLE:
            case ActivityInfo.LAUNCH_SINGLE_TASK:
                taskRecord = findTaskRecordByTaskAffinityLocked(userId, taskAffinity);
                if (taskRecord == null && !newTask) {
                    taskRecord = sourceTask;
                }
                break;
            case ActivityInfo.LAUNCH_SINGLE_INSTANCE:
                taskRecord = findTaskRecordByTaskAffinityLocked(userId, taskAffinity);
                break;
        }

        
        if (taskRecord == null || taskRecord.needNewTask()) {
            logRouteLocked("newTask", sourceRecord, activityInfo, resultTo, requestCode);
            return startActivityInNewTaskLocked(userId, intent, resolvedType, activityInfo, resultTo, resultWho,
                    requestCode, flags, options, sourceRecord, launchModeFlags, originalResultTo);
        }
        
        mAms.moveTaskToFront(taskRecord.id, 0);

        boolean notStartToFront = false;
        if (clearTop || singleTop || clearTask) {
            notStartToFront = true;
        }

        boolean startTaskToFront = !notStartToFront
                && ComponentUtils.intentFilterEquals(taskRecord.rootIntent, intent)
                && taskRecord.rootIntent.getFlags() == intent.getFlags();

        // DevxyzClone 1.1.4 (STUDY-FB-RETURN-ROUND2, D3): never suppress a
        // for-result start. A retry whose intent filter-equals the task
        // root (intentFilterEquals ignores extras) must still launch and
        // register its result instead of being silently dropped here.
        if (startTaskToFront && requestCode < 0) {
            logRouteLocked("ignore", sourceRecord, activityInfo, resultTo, requestCode);
            return 0;
        }

        ActivityRecord topActivityRecord = taskRecord.getTopActivityRecord();
        ActivityRecord targetActivityRecord = findActivityRecordByComponentName(userId, ComponentUtils.toComponentName(activityInfo));
        ActivityRecord newIntentRecord = null;
        boolean ignore = false;

        if (clearTop) {
            if (targetActivityRecord != null) {
                
                synchronized (targetActivityRecord.task.activities) {
                    for (int i = targetActivityRecord.task.activities.size() - 1; i >= 0; i--) {
                        ActivityRecord next = targetActivityRecord.task.activities.get(i);
                        if (next != targetActivityRecord) {
                            next.finished = true;
                            Log.d(TAG, "makerFinish: " + next.component.toString());
                        } else {
                            if (singleTop) {
                                newIntentRecord = targetActivityRecord;
                            } else {
                                
                                targetActivityRecord.finished = true;
                            }
                            break;
                        }
                    }
                }
            }
        }

        if (singleTop && !clearTop) {
            if (ComponentUtils.intentFilterEquals(topActivityRecord.intent, intent)) {
                newIntentRecord = topActivityRecord;
            } else {
                synchronized (mLaunchingActivities) {
                    for (ActivityRecord launchingActivity : mLaunchingActivities) {
                        if (!launchingActivity.finished && launchingActivity.component.equals(intent.getComponent())) {
                            
                            ignore = true;
                        }
                    }
                }
            }
        }

        if (activityInfo.launchMode == ActivityInfo.LAUNCH_SINGLE_TASK && !clearTop) {
            if (ComponentUtils.intentFilterEquals(topActivityRecord.intent, intent)) {
                newIntentRecord = topActivityRecord;
            } else {
                ActivityRecord record = findActivityRecordByComponentName(userId, ComponentUtils.toComponentName(activityInfo));
                if (record != null) {
                    
                    newIntentRecord = record;
                    
                    synchronized (taskRecord.activities) {
                        for (int i = taskRecord.activities.size() - 1; i >= 0; i--) {
                            ActivityRecord next = taskRecord.activities.get(i);
                            if (next != record) {
                                next.finished = true;
                            } else {
                                break;
                            }
                        }
                    }
                }
            }
        }

        if (activityInfo.launchMode == ActivityInfo.LAUNCH_SINGLE_INSTANCE) {
            newIntentRecord = topActivityRecord;
        }

        
        if (clearTask && newTask) {
            for (ActivityRecord activity : taskRecord.activities) {
                activity.finished = true;
            }
        }

        boolean deliveredNewIntent = false;
        if (newIntentRecord != null && requestCode < 0) {
            logRouteLocked("newIntent", sourceRecord, activityInfo, resultTo, requestCode);
            deliveredNewIntent = deliverNewIntentLocked(newIntentRecord, intent);
            if (!deliveredNewIntent) {
                // Base49: a failed delivery (dead process) falls through
                // to a fresh launch below instead of dropping the start.
                newIntentRecord.finished = true;
            }
        } else if (newIntentRecord != null) {
            // DevxyzClone 1.1.4 (STUDY-FB-RETURN-ROUND2, D2): a for-result
            // start is never satisfied by onNewIntent delivery to a stale
            // record — deliverNewIntentLocked reads neither resultTo /
            // resultWho nor requestCode, so the caller's result
            // registration would be silently discarded (AOSP likewise
            // refuses to reuse a task for a for-result start). Finish the
            // stale record and fall through to the tail, so the new
            // attempt launches fresh with a live registration. (1.2.1
            // finished it with a direct unguarded finishActivity call;
            // here the finishAllActivity(userId) below does it, with
            // base49's null guards — same mechanism, no double finish.)
            newIntentRecord.finished = true;
        }
        finishAllActivity(userId);

        if (deliveredNewIntent) {
            return 0;
        } else if (newIntentRecord == null && ignore && requestCode < 0) {
            logRouteLocked("ignore", sourceRecord, activityInfo, resultTo, requestCode);
            return 0;
        } else if (newIntentRecord == null && ignore) {
            // DevxyzClone 1.3.2: never silently drop a for-result start
            // because a same-component launch is in flight - fall
            // through and launch fresh so the result registration lives.
            logRouteLocked("ignore-forResult-launch", sourceRecord, activityInfo, resultTo, requestCode);
        }

        if (resultTo == null && requestCode >= 0) {
            // DevxyzClone 1.3.2: caller unknown (no record for the
            // caller's token, tasks or launching set). NEVER re-register
            // the result to the target task's top activity - it ignores
            // the foreign requestCode and the real caller waits forever,
            // while the top activity may receive a result it never
            // asked for. Launch non-result and say so loudly.
            DiagLog.log("startActivityLocked UNKNOWN-CALLER userId=" + userId
                    + " cmp=" + activityInfo.packageName + "/" + activityInfo.name
                    + " requestCode=" + requestCode
                    + " resultWho=" + resultWho
                    + " hasToken=" + (originalResultTo != null));
            // 1.3.4: answer the caller instead of launching a login UI
            // whose result can never return. If the synthesized
            // RESULT_CANCELED was delivered, do NOT also launch (that
            // would give the caller a cancel AND a stray UI). Only when
            // delivery was impossible (no record/process for the token)
            // fall back to the old launch-without-registration, loudly.
            if (originalResultTo != null && deliverResultCanceled(userId, originalResultTo,
                    resultWho, requestCode, "unknown-caller")) {
                return -1;
            }
            DiagLog.log("startActivityLocked UNKNOWN-CALLER cancel undeliverable userId=" + userId
                    + " requestCode=" + requestCode
                    + " -> launching without result registration");
            requestCode = -1;
        }
        // DevxyzClone 1.1.4 (STUDY-FB-RETURN-ROUND2, D4): when the caller
        // IS known, resultTo is already the caller's own token and is
        // never rewritten to the source task's top activity (base49 did
        // rewrite it) — a result registered to the wrong activity is
        // ignored there for its foreign requestCode, and the real caller
        // waits forever.
        logRouteLocked("sourceTask", sourceRecord, activityInfo, resultTo, requestCode);
        return startActivityInSourceTask(intent,
                resolvedType, resultTo, resultWho, requestCode, flags, options, userId, topActivityRecord, activityInfo, launchModeFlags, sourceRecord, originalResultTo);
    }

    // DevxyzClone 1.1.3 (STUDY-FB-NATIVE-RETURN): one DiagLog line per
    // routed start, recording which branch of startActivityLocked took
    // the launch. route=newTask/newIntent on a requestCode >= 0 start
    // means the for-result registration was dropped container-side;
    // route=sourceTask means the result was registered with the real AMS.
    private void logRouteLocked(String route, ActivityRecord sourceRecord, ActivityInfo activityInfo,
                                IBinder resultTo, int requestCode) {
        String caller = sourceRecord != null && sourceRecord.info != null
                ? sourceRecord.info.packageName : "null";
        String target = activityInfo != null
                ? activityInfo.packageName + "/" + activityInfo.name : "null";
        DiagLog.log("startActivityLocked route=" + route
                + " cmp=" + target
                + " requestCode=" + requestCode
                + " resultTo=" + (resultTo != null)
                + " caller=" + caller);
    }

    private boolean deliverNewIntentLocked(ActivityRecord activityRecord, Intent intent) {
        if (activityRecord == null || activityRecord.processRecord == null
                || activityRecord.processRecord.bActivityThread == null) {
            return false;
        }
        try {
            activityRecord.processRecord.bActivityThread.handleNewIntent(activityRecord.token, intent);
            return true;
        } catch (RemoteException e) {
            Log.w(TAG, "Failed to deliver new intent to " + activityRecord.component, e);
            return false;
        }
    }

    private Intent startActivityProcess(int userId, Intent intent, ActivityInfo
            info, ActivityRecord record) {
        ProxyActivityRecord stubRecord = new ProxyActivityRecord(userId, info, intent, record);
        ProcessRecord targetApp = BProcessManagerService.get().startProcessLocked(info.packageName, info.processName, userId, -1, Binder.getCallingPid());
        if (targetApp == null) {
            throw new RuntimeException("Unable to create process, name:" + info.name);
        }
        return getStartStubActivityIntentInner(intent, targetApp.bpid, userId, stubRecord, info);
    }

    private int startActivityInNewTaskLocked(int userId, Intent intent, String resolvedType, ActivityInfo
            activityInfo, IBinder resultTo, String resultWho, int requestCode, int flags,
            Bundle options, ActivityRecord sourceRecord, int launchMode, IBinder originalResultTo) {
        boolean forResult = requestCode >= 0 && sourceRecord != null && sourceRecord.processRecord != null;
        if (requestCode >= 0 && !forResult) {
            // 1.3.2: result registration impossible (caller record or its
            // process unknown) - never silent.
            // 1.3.4: synthesize RESULT_CANCELED to the caller token kept
            // from before nulling; if delivered, do not launch at all
            // (cancel + stray login UI would be a double outcome). Only
            // an undeliverable cancel falls back to launching without
            // result registration.
            DiagLog.log("startActivityInNewTaskLocked UNKNOWN-CALLER userId=" + userId
                    + " cmp=" + activityInfo.packageName + "/" + activityInfo.name
                    + " requestCode=" + requestCode
                    + " sourceRecord=" + (sourceRecord != null)
                    + " hasToken=" + (originalResultTo != null));
            if (originalResultTo != null && deliverResultCanceled(userId, originalResultTo,
                    resultWho, requestCode, "unknown-caller-newTask")) {
                return -1;
            }
            DiagLog.log("startActivityInNewTaskLocked UNKNOWN-CALLER cancel undeliverable userId="
                    + userId + " requestCode=" + requestCode
                    + " -> launching without result registration");
        }
        ActivityRecord record = newActivityRecord(intent, activityInfo, resultTo, userId);
        // DevxyzClone 1.1.5 (STUDY-KATANA-SIDE): stamp the caller onto the
        // record NOW, while startActivityLocked's resolution of it (from
        // the launch's resultTo) is certain. getCallingPackage /
        // getCallingActivity answer from the stamp first, so a later
        // pruning of the caller's record can no longer collapse the
        // answer.
        if (sourceRecord != null && sourceRecord.info != null) {
            record.callerPackage = sourceRecord.info.packageName;
            record.callerComponent = sourceRecord.component;
        }
        Intent shadow;
        try {
            shadow = startActivityProcess(userId, intent, activityInfo, record);
        } catch (Throwable t) {
            // 1.3.4: a launch failure on a for-result start must ANSWER
            // the caller, not propagate and leave the SDK hanging.
            DiagLog.log("startActivityInNewTaskLocked LAUNCH-FAIL userId=" + userId
                    + " cmp=" + activityInfo.packageName + "/" + activityInfo.name
                    + " requestCode=" + requestCode + " err=" + t);
            if (requestCode >= 0) {
                deliverResultCanceled(userId, originalResultTo, resultWho, requestCode,
                        "process-start-failed");
            }
            return -1;
        }

        if (!forResult) {
            // DevxyzClone 1.1.4 (STUDY-FB-RETURN-ROUND2, D1): the task
            // flags are added ONLY on the non-result path. A result-bearing
            // shadow must never carry FLAG_ACTIVITY_NEW_TASK: the real AMS
            // answers "result requested + NEW_TASK" by immediately sending
            // RESULT_CANCELED to the caller and nulling the registration
            // (ActivityStarter.sendNewTaskResultRequestIfNeeded), so the
            // callee's setResult(RESULT_OK) would have nowhere to go. The
            // source-task branch has always kept this invariant — it adds
            // NEW_TASK only when resultTo == null.
            shadow.addFlags(Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
            shadow.addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT);
            shadow.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        shadow.addFlags(launchMode);

        if (forResult) {
            // DevxyzClone 1.1.3 (STUDY-FB-NATIVE-RETURN, break point #1): a
            // for-result launch routed to a new task must keep its result
            // registration with the real AMS, using the same mechanism as
            // the source-task branch. Plain Context.startActivity cannot
            // carry a result request, so the caller's onActivityResult was
            // never invoked and the result was silently discarded (ML
            // Facebook native login: auth page shown, result lost).
            // Base49's realStartActivityLocked return code propagates, so
            // a failed registration is visible to startActivityAms /
            // startActivitiesLocked instead of reading as success.
            int rc = realStartActivityLocked(sourceRecord.processRecord.appThread, shadow, resolvedType,
                    resultTo, resultWho, requestCode, flags, options);
            answerLaunchFailure(userId, originalResultTo, resultWho, requestCode, rc,
                    "newTask-realStart");
            return rc;
        }

        try {
            BlackBoxCore.getContext().startActivity(shadow);
        } catch (Throwable t) {
            DiagLog.log("startActivityInNewTaskLocked LAUNCH-FAIL context-start userId=" + userId
                    + " cmp=" + activityInfo.packageName + "/" + activityInfo.name
                    + " requestCode=" + requestCode + " err=" + t);
            if (requestCode >= 0) {
                // Reached only when the UNKNOWN-CALLER cancel above was
                // undeliverable, so this attempt cannot double-deliver.
                deliverResultCanceled(userId, originalResultTo, resultWho, requestCode,
                        "context-start-failed");
            }
            return -1;
        }
        return 0;
    }

    private int startActivityInSourceTask(Intent intent, String resolvedType,
                                          IBinder resultTo, String resultWho, int requestCode, int flags,
                                          Bundle options,
                                          int userId, ActivityRecord sourceRecord, ActivityInfo activityInfo, int launchMode,
                                          ActivityRecord callerRecord, IBinder originalResultTo) {
        if (sourceRecord == null || sourceRecord.processRecord == null
                || sourceRecord.processRecord.appThread == null) {
            // Base49 guard (1.2.1 dropped it and would NPE on a null top
            // record), but fall back through the expanded new-task path so
            // a for-result start keeps its D1 registration and caller
            // stamp instead of degrading to a plain NEW_TASK launch.
            return startActivityInNewTaskLocked(userId, intent, resolvedType, activityInfo, resultTo, resultWho,
                    requestCode, flags, options, callerRecord, launchMode, originalResultTo);
        }
        ActivityRecord selfRecord = newActivityRecord(intent, activityInfo, resultTo, userId);
        // DevxyzClone 1.1.5 (STUDY-KATANA-SIDE): same caller stamp as the
        // new-task branch. NOTE: this method's existing "sourceRecord"
        // parameter is the TARGET task's top record (the tail passes it
        // for its appThread), NOT the resolved caller — when the target
        // task is a pre-existing Katana task it is a Katana activity, and
        // stamping from it would name Katana as its own caller. The
        // resolved caller is therefore passed separately (callerRecord,
        // startActivityLocked's sourceRecord) and is the only stamp
        // source; null leaves the stamp unset.
        if (callerRecord != null && callerRecord.info != null) {
            selfRecord.callerPackage = callerRecord.info.packageName;
            selfRecord.callerComponent = callerRecord.component;
        }
        Intent shadow;
        try {
            shadow = startActivityProcess(userId, intent, activityInfo, selfRecord);
        } catch (Throwable t) {
            // 1.3.4: answer a for-result caller on launch failure.
            DiagLog.log("startActivityInSourceTask LAUNCH-FAIL userId=" + userId
                    + " cmp=" + activityInfo.packageName + "/" + activityInfo.name
                    + " requestCode=" + requestCode + " err=" + t);
            if (requestCode >= 0) {
                deliverResultCanceled(userId, originalResultTo, resultWho, requestCode,
                        "process-start-failed-sourceTask");
            }
            return -1;
        }
        shadow.setAction(UUID.randomUUID().toString());
        shadow.addFlags(launchMode);
        if (resultTo == null) {
            shadow.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        int rc = realStartActivityLocked(sourceRecord.processRecord.appThread, shadow, resolvedType, resultTo, resultWho, requestCode, flags, options);
        answerLaunchFailure(userId, originalResultTo, resultWho, requestCode, rc,
                "sourceTask-realStart");
        return rc;
    }

    private int realStartActivityLocked(IInterface appThread, Intent intent, String resolvedType,
                                        IBinder resultTo, String resultWho, int requestCode, int flags,
                                        Bundle options) {
        try {
            flags &= ~ActivityManagerCompat.START_FLAG_DEBUG;
            flags &= ~ActivityManagerCompat.START_FLAG_NATIVE_DEBUGGING;
            flags &= ~ActivityManagerCompat.START_FLAG_TRACK_ALLOCATION;

            Integer result = BRIActivityManager.get(BRActivityManagerNative.get().getDefault()).startActivity(appThread, BlackBoxCore.getHostPkg(), intent,
                    resolvedType, resultTo, resultWho, requestCode, flags, null, options);
            return result != null ? result : -1;
        } catch (Throwable e) {
            Log.e(TAG, "Failed to ask ActivityManager to start " + intent, e);
            // 1.3.4: an exception here means the launch outcome is
            // UNKNOWN (AMS may have launched and registered the result),
            // unlike a negative return code which is AMS's definite
            // refusal. The sentinel keeps answerLaunchFailure from
            // synthesizing a RESULT_CANCELED that could double-deliver
            // alongside a real result.
            DiagLog.log("realStartActivityLocked outcome-unknown requestCode=" + requestCode
                    + " err=" + e);
            return LAUNCH_OUTCOME_UNKNOWN;
        }
    }

    private ActivityRecord getTopActivityRecord() {
        synchronized (mTasks) {
            synchronizeTasks();
        }
        List<TaskRecord> tasks = new LinkedList<>(mTasks.values());
        if (tasks.isEmpty())
            return null;
        return tasks.get(tasks.size() - 1).getTopActivityRecord();
    }

    private Intent getStartStubActivityIntentInner(Intent intent, int vpid,
                                                   int userId, ProxyActivityRecord target,
                                                   ActivityInfo activityInfo) {
        Intent shadow = new Intent();
        TypedArray typedArray = null;
        try {
            Resources resources = PackageManagerCompat.getResources(BlackBoxCore.getContext(), activityInfo.applicationInfo);
            int id;
            if (activityInfo.theme != 0) {
                id = activityInfo.theme;
            } else {
                id = activityInfo.applicationInfo.theme;
            }
            assert resources != null;
            typedArray = resources.newTheme().obtainStyledAttributes(id, BRRstyleable.get().Window());
            boolean windowIsTranslucent = typedArray.getBoolean(BRRstyleable.get().Window_windowIsTranslucent(), false);
            boolean forceOpaqueProxy = shouldForceOpaqueProxy(activityInfo);
            if (windowIsTranslucent && !forceOpaqueProxy) {
                shadow.setComponent(new ComponentName(BlackBoxCore.getHostPkg(), ProxyManifest.TransparentProxyActivity(vpid)));
            } else {
                shadow.setComponent(new ComponentName(BlackBoxCore.getHostPkg(), ProxyManifest.getProxyActivity(vpid)));
            }
            Slog.d(TAG, activityInfo + ", windowIsTranslucent: " + windowIsTranslucent
                    + ", forceOpaqueProxy: " + forceOpaqueProxy);
        } catch (Throwable e) {
            e.printStackTrace();
            shadow.setComponent(new ComponentName(BlackBoxCore.getHostPkg(), ProxyManifest.getProxyActivity(vpid)));
        } finally {
            if (typedArray != null) {
                typedArray.recycle();
            }
        }
        // DevxyzClone 1.3.2: carry the guest intent's flags onto the
        // shadow. Dropping them lost FLAG_ACTIVITY_FORWARD_RESULT
        // (result never forwarded to the original caller), CLEAR_TOP /
        // SINGLE_TOP task semantics and GRANT_READ_URI_PERMISSION.
        // Task-creation flags stay owned by the branch logic in
        // startActivityInNewTaskLocked / startActivityInSourceTask
        // (NEW_TASK on a for-result shadow makes real AMS cancel the
        // registration; CLEAR_TASK would clear the host proxy task -
        // guest clear-task is already applied virtually above).
        shadow.addFlags(intent.getFlags()
                & ~Intent.FLAG_ACTIVITY_NEW_TASK
                & ~Intent.FLAG_ACTIVITY_MULTIPLE_TASK
                & ~Intent.FLAG_ACTIVITY_NEW_DOCUMENT
                & ~Intent.FLAG_ACTIVITY_CLEAR_TASK);
        IntentSanitizer.sanitizeClassExtrasForIpc(intent);
        ProxyActivityRecord.saveStub(shadow, intent, target.mActivityInfo, target.mActivityRecord, target.mUserId);
        return shadow;
    }

    private boolean shouldForceOpaqueProxy(ActivityInfo activityInfo) {
        if (activityInfo == null) {
            return false;
        }

        // Samsung Health's sign-in authenticator declares a translucent window, but
        // running it through TransparentProxyActivity leaves the proxy task top-resumed
        // while the real auth windows are focused. That stalls the sign-in flow.
        return "com.sec.android.app.shealth".equals(activityInfo.packageName)
                && "com.samsung.android.app.shealth.accounts.AuthenticatorActivity".equals(activityInfo.name);
    }

    private void finishAllActivity(int userId) {
        for (TaskRecord task : mTasks.values()) {
            for (ActivityRecord activity : task.activities) {
                if (activity.userId == userId) {
                    if (activity.finished) {
                        if (activity.processRecord == null || activity.processRecord.bActivityThread == null) {
                            continue;
                        }
                        try {
                            activity.processRecord.bActivityThread.finishActivity(activity.token);
                        } catch (RemoteException ignored) {
                        } catch (RuntimeException error) {
                            Log.w(TAG, "Could not finish guest activity " + activity.component, error);
                        }
                    }
                }
            }
        }
    }

    public void removeUser(int userId) {
        synchronized (mTasks) {
            for (TaskRecord task : mTasks.values()) {
                if (task.userId != userId) {
                    continue;
                }
                for (ActivityRecord activity : task.activities) {
                    activity.finished = true;
                }
            }
        }
        finishAllActivity(userId);

        synchronized (mTasks) {
            Iterator<Map.Entry<Integer, TaskRecord>> tasks = mTasks.entrySet().iterator();
            while (tasks.hasNext()) {
                if (tasks.next().getValue().userId == userId) {
                    tasks.remove();
                }
            }
        }
        synchronized (mLaunchingActivities) {
            Iterator<ActivityRecord> launching = mLaunchingActivities.iterator();
            while (launching.hasNext()) {
                ActivityRecord record = launching.next();
                if (record.userId == userId) {
                    mHandler.removeMessages(LAUNCH_TIME_OUT, record);
                    launching.remove();
                }
            }
        }
    }

    ActivityRecord newActivityRecord(Intent intent, ActivityInfo info, IBinder resultTo,
                                     int userId) {
        ActivityRecord targetRecord = ActivityRecord.create(intent, info, resultTo, userId);
        synchronized (mLaunchingActivities) {
            mLaunchingActivities.add(targetRecord);
            Message obtain = Message.obtain(mHandler, LAUNCH_TIME_OUT, targetRecord);
            mHandler.sendMessageDelayed(obtain, 2000);
        }
        return targetRecord;
    }

    private ActivityRecord findActivityRecordByComponentName(int userId, ComponentName
            componentName) {
        ActivityRecord record = null;
        for (TaskRecord next : mTasks.values()) {
            if (userId == next.userId) {
                for (ActivityRecord activity : next.activities) {
                    if (activity.component.equals(componentName)) {
                        record = activity;
                        break;
                    }
                }
            }
        }
        return record;
    }

    private ActivityRecord findActivityRecordByToken(int userId, IBinder token) {
        ActivityRecord record = null;
        if (token != null) {
            for (TaskRecord next : mTasks.values()) {
                if (userId == next.userId) {
                    for (ActivityRecord activity : next.activities) {
                        if (activity.token == token) {
                            record = activity;
                            break;
                        }
                    }
                }
            }
            if (record == null) {
                // 1.3.2: a caller still in the launching set (created but
                // its task already pruned by synchronizeTasks) is still a
                // known caller - find it here before declaring unknown.
                synchronized (mLaunchingActivities) {
                    for (ActivityRecord activity : mLaunchingActivities) {
                        if (activity.userId == userId && activity.token == token) {
                            record = activity;
                            break;
                        }
                    }
                }
            }
        }
        return record;
    }

    // DevxyzClone 1.3.2: synthesize RESULT_CANCELED to a for-result
    // caller whose start could not launch. Delivery goes through the
    // caller process's IBActivityThread (new AIDL method); every outcome
    // is DiagLogged - a canceled answer the caller never receives must
    // at least leave evidence.
    // 1.3.4: returns whether the cancel was actually handed to the
    // caller process, so callers can avoid a double outcome (cancel +
    // launch, or cancel + cancel). The token search also falls back to
    // other users' tasks/launching set: a caller record filed under a
    // different virtual user (e.g. a GMS-user activity calling into an
    // app-user target) is still the same binder token, and answering it
    // beats declaring it unknown.
    private boolean deliverResultCanceled(int userId, IBinder resultTo, String resultWho,
                                       int requestCode, String reason) {
        try {
            ActivityRecord caller = findActivityRecordByToken(userId, resultTo);
            if (caller == null && resultTo != null) {
                caller = findActivityRecordByTokenAnyUser(resultTo);
                if (caller != null) {
                    DiagLog.log("deliverResultCanceled caller found under userId="
                            + caller.userId + " (start userId=" + userId + ")"
                            + " requestCode=" + requestCode + " reason=" + reason);
                }
            }
            if (caller == null || caller.processRecord == null
                    || caller.processRecord.bActivityThread == null) {
                DiagLog.log("deliverResultCanceled NO-CALLER userId=" + userId
                        + " requestCode=" + requestCode + " reason=" + reason
                        + " callerFound=" + (caller != null)
                        + " hasToken=" + (resultTo != null));
                return false;
            }
            caller.processRecord.bActivityThread.deliverActivityResult(
                    caller.token, resultWho, requestCode,
                    android.app.Activity.RESULT_CANCELED, null);
            DiagLog.log("deliverResultCanceled OK caller="
                    + (caller.info != null ? caller.info.packageName : "null")
                    + " requestCode=" + requestCode + " reason=" + reason);
            return true;
        } catch (Throwable t) {
            DiagLog.log("deliverResultCanceled FAIL requestCode=" + requestCode
                    + " reason=" + reason + " err=" + t);
            return false;
        }
    }

    private ActivityRecord findActivityRecordByTokenAnyUser(IBinder token) {
        if (token == null) {
            return null;
        }
        for (TaskRecord next : mTasks.values()) {
            for (ActivityRecord activity : next.activities) {
                if (activity.token == token) {
                    return activity;
                }
            }
        }
        synchronized (mLaunchingActivities) {
            for (ActivityRecord activity : mLaunchingActivities) {
                if (activity.token == token) {
                    return activity;
                }
            }
        }
        return null;
    }

    // DevxyzClone 1.3.4: a definite launch failure (negative AMS return
    // code) on a for-result start synthesizes RESULT_CANCELED exactly
    // once - this helper is the single place that decision is made for
    // the realStart paths, and each start call reaches at most one of
    // them before returning. LAUNCH_OUTCOME_UNKNOWN never synthesizes:
    // AMS may have launched, and a real result may still arrive.
    private void answerLaunchFailure(int userId, IBinder originalResultTo, String resultWho,
                                     int requestCode, int rc, String where) {
        if (requestCode < 0 || rc >= 0) {
            return;
        }
        if (rc == LAUNCH_OUTCOME_UNKNOWN) {
            DiagLog.log("answerLaunchFailure SKIP outcome-unknown where=" + where
                    + " userId=" + userId + " requestCode=" + requestCode);
            return;
        }
        DiagLog.log("answerLaunchFailure where=" + where + " userId=" + userId
                + " requestCode=" + requestCode + " rc=" + rc
                + " -> synthesize RESULT_CANCELED");
        deliverResultCanceled(userId, originalResultTo, resultWho, requestCode,
                "launch-failed-" + where);
    }

    private TaskRecord findTaskRecordByTaskAffinityLocked(int userId, String taskAffinity) {
        synchronized (mTasks) {
            for (TaskRecord next : mTasks.values()) {
                if (userId == next.userId && next.taskAffinity.equals(taskAffinity))
                    return next;
            }
            return null;
        }
    }

    private TaskRecord findTaskRecordByTokenLocked(int userId, IBinder token) {
        synchronized (mTasks) {
            for (TaskRecord next : mTasks.values()) {
                if (userId == next.userId) {
                    for (ActivityRecord activity : next.activities) {
                        if (activity.token == token) {
                            return next;
                        }
                    }
                }
            }
            return null;
        }
    }

    public void onActivityCreated(ProcessRecord processRecord, int taskId, IBinder
            token, ActivityRecord record) {
        synchronized (mLaunchingActivities) {
            mLaunchingActivities.remove(record);
            mHandler.removeMessages(LAUNCH_TIME_OUT, record);
        }
        synchronized (mTasks) {
            synchronizeTasks();
            TaskRecord taskRecord = mTasks.get(taskId);
            if (taskRecord == null) {
                taskRecord = new TaskRecord(taskId, record.userId, ComponentUtils.getTaskAffinity(record.info));
                taskRecord.rootIntent = record.intent;
                mTasks.put(taskId, taskRecord);
            }
            record.token = token;
            record.processRecord = processRecord;
            record.task = taskRecord;
            taskRecord.addTopActivity(record);
            Log.d(TAG, "onActivityCreated : " + record.component.toString());
        }
    }

    public void onActivityResumed(int userId, IBinder token) {
        synchronized (mTasks) {
            synchronizeTasks();
            ActivityRecord activityRecord = findActivityRecordByToken(userId, token);
            if (activityRecord == null) {
                return;
            }
            Log.d(TAG, "onActivityResumed : " + activityRecord.component.toString());
            activityRecord.task.removeActivity(activityRecord);
            activityRecord.task.addTopActivity(activityRecord);
        }
    }

    public void onActivityDestroyed(int userId, IBinder token) {
        synchronized (mTasks) {
            synchronizeTasks();
            ActivityRecord activityRecord = findActivityRecordByToken(userId, token);
            if (activityRecord == null) {
                return;
            }
            activityRecord.finished = true;
            Log.d(TAG, "onActivityDestroyed : " + activityRecord.component.toString());
            activityRecord.task.removeActivity(activityRecord);
        }
    }

    public void onFinishActivity(int userId, IBinder token) {
        synchronized (mTasks) {
            synchronizeTasks();
            ActivityRecord activityRecord = findActivityRecordByToken(userId, token);
            if (activityRecord == null) {
                return;
            }
            activityRecord.finished = true;
            Log.d(TAG, "onFinishActivity : " + activityRecord.component.toString());
        }
    }

    public String getCallingPackage(IBinder token, int userId) {
        synchronized (mTasks) {
            synchronizeTasks();
            ActivityRecord activityRecordByToken = findActivityRecordByToken(userId, token);
            if (activityRecordByToken != null) {
                ActivityRecord resultTo = findActivityRecordByToken(userId, activityRecordByToken.resultTo);
                boolean resultToFound = resultTo != null;
                // DevxyzClone 1.1.5 (STUDY-KATANA-SIDE): the caller stamped
                // on the record at creation time wins over the resultTo
                // re-lookup, which collapses whenever either record has
                // been pruned from the task set. Base49's privacy fallback
                // (own virtual package, never the host) is kept for the
                // both-miss case; 1.2.1 answered the host package there.
                String answer;
                if (activityRecordByToken.callerPackage != null) {
                    answer = activityRecordByToken.callerPackage;
                } else if (resultToFound) {
                    answer = resultTo.info.packageName;
                } else if (activityRecordByToken.info != null && activityRecordByToken.info.packageName != null) {
                    answer = activityRecordByToken.info.packageName;
                } else {
                    answer = BlackBoxCore.getAppPackageName();
                }
                // DevxyzClone 1.1.5 (STUDY-KATANA-SIDE, observation hook):
                // Katana asking who called it is the decisive observation.
                if (activityRecordByToken.info != null
                        && "com.facebook.katana".equals(activityRecordByToken.info.packageName)) {
                    DiagLog.log("getCallingPackage for=com.facebook.katana -> " + answer
                            + " resultToFound=" + resultToFound);
                }
                return answer;
            }
            // Android returns null when there is no calling activity. Returning the
            // host package here only leaks host identity without helping the guest.
            return BlackBoxCore.getAppPackageName();
        }
    }

    public ComponentName getCallingActivity(IBinder token, int userId) {
        synchronized (mTasks) {
            synchronizeTasks();
            ActivityRecord activityRecordByToken = findActivityRecordByToken(userId, token);
            if (activityRecordByToken != null) {
                // DevxyzClone 1.1.5 (STUDY-KATANA-SIDE): stamped caller
                // first, same contract as getCallingPackage; base49's
                // privacy fallback below applies only when both the stamp
                // and the resultTo re-lookup miss.
                if (activityRecordByToken.callerComponent != null) {
                    return activityRecordByToken.callerComponent;
                }
                ActivityRecord resultTo = findActivityRecordByToken(userId, activityRecordByToken.resultTo);
                if (resultTo != null) {
                    return resultTo.component;
                }
                // Privacy: fall back to the current virtual activity (best-effort).
                if (activityRecordByToken.component != null) {
                    return activityRecordByToken.component;
                }
            }
            String appPkg = BlackBoxCore.getAppPackageName();
            if (appPkg != null) {
                return new ComponentName(appPkg, ProxyActivity.P0.class.getName());
            }
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private void synchronizeTasks() {
        if (mAms == null) {
            return;
        }
        final List<ActivityManager.RecentTaskInfo> recentTasks;
        try {
            recentTasks = mAms.getRecentTasks(100, 0);
        } catch (RuntimeException error) {
            Slog.w(TAG, "Could not refresh recent tasks; retaining current task state", error);
            return;
        }
        if (recentTasks == null) {
            return;
        }
        Map<Integer, TaskRecord> newTacks = new LinkedHashMap<>();
        for (int i = recentTasks.size() - 1; i >= 0; i--) {
            ActivityManager.RecentTaskInfo next = recentTasks.get(i);
            TaskRecord taskRecord = mTasks.get(next.id);
            if (taskRecord == null)
                continue;
            newTacks.put(next.id, taskRecord);
        }
        mTasks.clear();
        mTasks.putAll(newTacks);
    }
}
