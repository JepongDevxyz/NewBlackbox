package top.niunaijun.blackbox.fake.service;

import android.Manifest;
import android.app.ActivityManager;
import android.app.IServiceConnection;
import android.content.ComponentName;
import android.content.Context;
import android.content.IIntentReceiver;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.ResolveInfo;
import android.os.IBinder;
import android.os.IInterface;
import android.text.TextUtils;
import android.util.Log;

import java.lang.ref.WeakReference;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Objects;

import black.android.app.BRActivityManagerNative;
import black.android.app.BRActivityManagerOreo;
import black.android.app.BRIActivityManagerContentProviderHolder;
import black.android.app.BRLoadedApkReceiverDispatcher;
import black.android.app.BRLoadedApkReceiverDispatcherInnerReceiver;
import black.android.app.BRLoadedApkServiceDispatcher;
import black.android.app.BRLoadedApkServiceDispatcherInnerConnection;
import black.android.content.BRContentProviderHolderOreo;
import black.android.content.BRContentProviderNative;
import black.android.content.pm.BRUserInfo;
import black.android.util.BRSingleton;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.core.env.AppSystemEnv;
import top.niunaijun.blackbox.core.env.SamsungHealthCompat;
import top.niunaijun.blackbox.entity.AppConfig;
import top.niunaijun.blackbox.entity.am.RunningAppProcessInfo;
import top.niunaijun.blackbox.entity.am.RunningServiceInfo;
import top.niunaijun.blackbox.fake.delegate.ContentProviderDelegate;
import top.niunaijun.blackbox.fake.delegate.InnerReceiverDelegate;
import top.niunaijun.blackbox.fake.delegate.ServiceConnectionDelegate;
import top.niunaijun.blackbox.fake.frameworks.BActivityManager;
import top.niunaijun.blackbox.fake.frameworks.BPackageManager;
import top.niunaijun.blackbox.fake.hook.ClassInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;
import top.niunaijun.blackbox.fake.hook.ScanClass;
import top.niunaijun.blackbox.fake.service.base.PkgMethodProxy;
import top.niunaijun.blackbox.fake.service.context.providers.ContentProviderStub;
import top.niunaijun.blackbox.fake.service.context.providers.VirtualMediaProviderStub;
import top.niunaijun.blackbox.media.BlackBoxMediaContract;
import top.niunaijun.blackbox.proxy.ProxyManifest;
import top.niunaijun.blackbox.proxy.record.ProxyBroadcastRecord;
import top.niunaijun.blackbox.proxy.record.ProxyPendingRecord;
import top.niunaijun.blackbox.utils.DiagLog;
import top.niunaijun.blackbox.utils.MethodParameterUtils;
import top.niunaijun.blackbox.utils.Reflector;
import top.niunaijun.blackbox.utils.WebViewRendererSlots;
import top.niunaijun.blackbox.utils.compat.ActivityManagerCompat;
import top.niunaijun.blackbox.utils.compat.BuildCompat;
import top.niunaijun.blackbox.utils.compat.ParceledListSliceCompat;
import top.niunaijun.blackbox.utils.compat.TaskDescriptionCompat;
import top.niunaijun.blackbox.utils.Slog;

import static android.content.Context.RECEIVER_EXPORTED;
import static android.content.Context.RECEIVER_NOT_EXPORTED;
import static android.content.pm.PackageManager.GET_META_DATA;
import static android.content.pm.PackageManager.PERMISSION_GRANTED;


@ScanClass(ActivityManagerCommonProxy.class)
public class IActivityManagerProxy extends ClassInvocationStub {
    public static final String TAG = "ActivityManagerStub";
    // 1.3.2: network grant answers logged once per process per entry.
    private static final java.util.Set<String> sNetGrantLogged =
            java.util.Collections.synchronizedSet(new java.util.HashSet<String>());

    private static void diagNetGrantOnce(String entry, Object permission) {
        if (sNetGrantLogged.add(entry + "|" + permission)) {
            DiagLog.log(entry + " NET granted perm=" + permission);
        }
    }

    private static final String PKG_SAMSUNG_HEALTH = "com.sec.android.app.shealth";
    private static final String PKG_SAMSUNG_ACCOUNT = "com.osp.app.signin";
    private static final String AUTH_SAMSUNG_ACCOUNT_MANAGER_PROVIDER = "com.samsung.android.samsungaccount.accountmanagerprovider";

    @Override
    protected Object getWho() {
        Object iActivityManager = null;
        if (BuildCompat.isOreo()) {
            iActivityManager = BRActivityManagerOreo.get().IActivityManagerSingleton();
        } else if (BuildCompat.isL()) {
            iActivityManager = BRActivityManagerNative.get().gDefault();
        }
        return BRSingleton.get(iActivityManager).get();
    }

    @Override
    protected void inject(Object base, Object proxy) {
        Object iActivityManager = null;
        if (BuildCompat.isOreo()) {
            iActivityManager = BRActivityManagerOreo.get().IActivityManagerSingleton();
        } else if (BuildCompat.isL()) {
            iActivityManager = BRActivityManagerNative.get().gDefault();
        }
        BRSingleton.get(iActivityManager)._set_mInstance(proxy);
    }

    @Override
    public boolean isBadEnv() {
        return getProxyInvocation() != getWho();
    }

    @Override
    protected void onBindMethod() {
        super.onBindMethod();
        addMethodHook(new PkgMethodProxy("getAppStartMode"));
        addMethodHook(new PkgMethodProxy("setAppLockedVerifying"));
        addMethodHook(new PkgMethodProxy("reportJunkFromApp"));
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        try {
            return super.invoke(proxy, method, args);
        } catch (SecurityException e) {
            
            String methodName = method.getName();
            Slog.w(TAG, "ActivityManager invoke: SecurityException in " + methodName + ", returning safe default", e);
            
            
            if (methodName.startsWith("set") || methodName.startsWith("update")) {
                return null; 
            } else if (methodName.startsWith("get") || methodName.startsWith("query")) {
                return null; 
            } else if (methodName.startsWith("start") || methodName.startsWith("bind")) {
                return false; 
            } else if (methodName.startsWith("stop") || methodName.startsWith("unbind")) {
                return true; 
            } else {
                return null; 
            }
        } catch (Exception e) {
            Slog.e(TAG, "ActivityManager invoke: Unexpected error in " + method.getName(), e);
            return super.invoke(proxy, method, args);
        }
    }

    // DevxyzClone 1.1.5 (STUDY-KATANA-SIDE §3/§5 #2): third mirror of
    // the 1.1.1 native-route predicate - IPackageManagerProxy and
    // ActivityManagerCommonProxy hold the other two copies, both
    // private static, so the predicate cannot be called from this class
    // and is replicated here from the same data sources. Keep in
    // lockstep: the route is active exactly when the current caller is
    // an ordinary clone app (not Katana itself, not the host, not a
    // Meta-family caller: aura/orca/wakizashi) AND Katana is installed
    // inside the container for the caller's virtual user. DevxyzClone
    // 1.1.6 (STUDY-WEB-ROUTE §3.1): com.mobile.legends is additionally
    // always inactive - it is force-routed to the web OAuth route.
    private static boolean isKatanaNativeRouteActive() {
        try {
            String callerPackage = BActivityThread.getAppPackageName();
            if (callerPackage == null
                    || "com.facebook.katana".equals(callerPackage)
                    || callerPackage.equals(BlackBoxCore.getHostPkg())
                    || "com.mobile.legends".equals(callerPackage)
                    || "com.facebook.aura".equals(callerPackage)
                    || "com.facebook.orca".equals(callerPackage)
                    || "com.facebook.wakizashi".equals(callerPackage)) {
                return false;
            }
            return BlackBoxCore.getBPackageManager()
                    .isInstalled("com.facebook.katana", BActivityThread.getUserId());
        } catch (Throwable ignored) {
        }
        return false;
    }

    // DevxyzClone merge: Meta provider authorities gated below; also used
    // to keep an allowed (native-route) Meta authority out of the base
    // open-host provider passthrough, so it resolves virtually instead.
    private static boolean isMetaProviderAuthority(String auth) {
        return auth != null && (auth.startsWith("com.facebook.katana")
                || auth.startsWith("com.facebook.orca")
                || auth.startsWith("com.facebook.wakizashi"));
    }

    // ===== 1.3.4 fail-closed login lanes (mirrors of the
    // ActivityManagerCommonProxy / IPackageManagerProxy predicates;
    // keep in lockstep) =====
    private static final String ACTION_CUSTOM_TABS_SERVICE =
            "android.support.customtabs.action.CustomTabsService";

    private static String targetPackageOf(Intent intent) {
        if (intent == null) {
            return null;
        }
        String pkg = intent.getPackage();
        if (pkg == null && intent.getComponent() != null) {
            pkg = intent.getComponent().getPackageName();
        }
        return pkg;
    }

    // GMS/GSF/Vending target (package/component or a
    // com.google.android.gms.* action). Host caller exempt: this lane
    // only governs guest processes.
    private static boolean isGoogleTarget(Intent intent) {
        if (intent == null) {
            return false;
        }
        try {
            String callerPackage = BActivityThread.getAppPackageName();
            if (callerPackage != null && callerPackage.equals(BlackBoxCore.getHostPkg())) {
                return false;
            }
            String pkg = targetPackageOf(intent);
            if ("com.google.android.gms".equals(pkg)
                    || "com.google.android.gsf".equals(pkg)
                    || "com.android.vending".equals(pkg)) {
                return true;
            }
            String act = intent.getAction();
            return act != null && act.startsWith("com.google.android.gms.");
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean isKatanaTarget(Intent intent) {
        if (intent == null) {
            return false;
        }
        if ("com.facebook.katana".equals(targetPackageOf(intent))) {
            return true;
        }
        String act = intent.getAction();
        return act != null && (act.startsWith("com.facebook.katana.")
                || act.startsWith("com.facebook.platform."));
    }

    // Katana hidden for this caller exactly when IPackageManagerProxy
    // hides it: ordinary clone caller and native route NOT active
    // (Katana itself / host / Meta-family / ML are all inside
    // isKatanaNativeRouteActive's exemptions, but Katana/host must not
    // be blocked from their own services, so they are exempt here too).
    private static boolean isKatanaHiddenForCaller() {
        try {
            String callerPackage = BActivityThread.getAppPackageName();
            if (callerPackage == null
                    || "com.facebook.katana".equals(callerPackage)
                    || callerPackage.equals(BlackBoxCore.getHostPkg())) {
                return false;
            }
            return !isKatanaNativeRouteActive();
        } catch (Throwable ignored) {
        }
        return false;
    }

    // Mirror of IPackageManagerProxy.isCustomTabsDisabledInClone.
    private static boolean isCustomTabsDisabledForCaller() {
        try {
            String callerPackage = BActivityThread.getAppPackageName();
            if (callerPackage == null
                    || "com.facebook.katana".equals(callerPackage)
                    || callerPackage.equals(BlackBoxCore.getHostPkg())) {
                return false;
            }
            return !isKatanaNativeRouteActive();
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean isCustomTabsServiceIntent(Intent intent) {
        return intent != null && ACTION_CUSTOM_TABS_SERVICE.equals(intent.getAction());
    }

    // 1.3.4: any *webview* component package counts as open for service
    // binding (Honor/MagicOS WebView provider is not on the AppSystemEnv
    // open list; IPackageManagerProxy already treats it as passthrough).
    private static boolean isWebViewComponent(Intent intent) {
        String pkg = targetPackageOf(intent);
        return pkg != null && pkg.toLowerCase().contains("webview");
    }

    // Bind-fail answer in the shape the hooked AIDL method returns:
    // boolean on old Android, int bind-result on newer (negative =
    // failure in ContextImpl.bindServiceCommon; -2 avoids the special
    // -1 not-perceptible value).
    private static Object bindFailReturn(Method method) {
        Class<?> rt = method != null ? method.getReturnType() : null;
        if (rt == boolean.class || rt == Boolean.class) {
            return false;
        }
        if (rt == int.class || rt == Integer.class) {
            return -2;
        }
        return null;
    }

    private static String intentSummary(Intent intent) {
        if (intent == null) {
            return "intent=null";
        }
        return "pkg=" + intent.getPackage()
                + " cmp=" + intent.getComponent()
                + " act=" + intent.getAction();
    }

    @ProxyMethod("getContentProvider")
    public static class GetContentProvider extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int authIndex = getAuthIndex();
            Object auth = args[authIndex];
            Object content = null;

            if (auth instanceof String) {
                if (ProxyManifest.isProxy((String) auth)) {
                    return method.invoke(who, args);
                }

                // DevxyzClone fix (round 4, ported from the frozen
                // Blacks-BlackBox fork): Meta cross-app providers (Katana /
                // Messenger / FB Lite SSO + platform providers) must not be
                // acquirable from inside a clone - their answers are
                // computed by the real apps against the host identity.
                String authStr = (String) auth;
                if (authStr.startsWith("com.facebook.katana")
                        || authStr.startsWith("com.facebook.orca")
                        || authStr.startsWith("com.facebook.wakizashi")) {
                    try {
                        String callerPackage = BActivityThread.getAppPackageName();
                        if (callerPackage != null
                                && !callerPackage.equals(BlackBoxCore.getHostPkg())
                                && !authStr.startsWith(callerPackage)) {
                            // DevxyzClone 1.1.5 (STUDY-KATANA-SIDE §3/§5
                            // #2): this block was the one 1.1.1 gate the
                            // port missed - it refused clone -> Katana
                            // provider acquisition even on the native
                            // route, where the provider being acquired is
                            // the CLONED Katana's own virtual provider.
                            // When the native route is active for this
                            // caller, do not block: fall through to the
                            // virtual provider resolution below. Off the
                            // native route the block is unchanged.
                            if (isKatanaNativeRouteActive()) {
                                DiagLog.log("getContentProvider ALLOWED meta-native auth=" + authStr
                                        + " caller=" + callerPackage);
                            } else {
                                Slog.w(TAG, "Blocked Meta provider access from clone: "
                                        + authStr + " caller=" + callerPackage);
                                DiagLog.log("getContentProvider BLOCKED meta auth=" + authStr
                                        + " caller=" + callerPackage);
                                return null;
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }

                if (BuildCompat.isQ()) {
                    args[1] = BlackBoxCore.getHostPkg();
                }

                if ("media".equals(auth)) {
                    args[authIndex] = ProxyManifest.getMediaProviderAuthority();
                    content = method.invoke(who, args);
                    if (content != null) {
                        ProviderInfo providerInfo = BlackBoxCore.getPackageManager()
                                .resolveContentProvider(ProxyManifest.getMediaProviderAuthority(), GET_META_DATA);
                        if (providerInfo != null) {
                            providerInfo = new ProviderInfo(providerInfo);
                            providerInfo.authority = BlackBoxMediaContract.PUBLIC_AUTHORITY;
                            Reflector.with(content).field("info").set(providerInfo);
                        }

                        IInterface provider = BuildCompat.isOreo()
                                ? BRContentProviderHolderOreo.get(content).provider()
                                : BRIActivityManagerContentProviderHolder.get(content).provider();
                        if (provider != null) {
                            IInterface wrapped = new VirtualMediaProviderStub().wrapper(provider, BlackBoxCore.getHostPkg());
                            if (BuildCompat.isOreo()) {
                                BRContentProviderHolderOreo.get(content)._set_provider(wrapped);
                            } else {
                                BRIActivityManagerContentProviderHolder.get(content)._set_provider(wrapped);
                            }
                        }
                    }
                    return content;
                }

                // 1.3.4 provider lane: a Google authority whose package is
                // VIRTUAL-installed for this user must be served by the
                // virtual branch below, never by the host copy (host GMS
                // answers under the host identity). Only when the package
                // is NOT virtual-installed does the old host passthrough
                // remain, and that decision is logged.
                String googleProviderPkg = null;
                if (authStr.contains("com.google.android.gms")) {
                    googleProviderPkg = "com.google.android.gms";
                } else if (authStr.contains("com.google.android.gsf")) {
                    googleProviderPkg = "com.google.android.gsf";
                } else if (authStr.contains("com.android.vending")) {
                    googleProviderPkg = "com.android.vending";
                }
                boolean googleVirtualInstalled = false;
                if (googleProviderPkg != null) {
                    try {
                        googleVirtualInstalled = BlackBoxCore.getBPackageManager()
                                .isInstalled(googleProviderPkg, BActivityThread.getUserId());
                    } catch (Throwable ignored) {
                    }
                    DiagLog.log("getContentProvider google auth=" + authStr
                            + " pkg=" + googleProviderPkg
                            + " caller=" + BActivityThread.getAppPackageName()
                            + " virtualInstalled=" + googleVirtualInstalled
                            + " lane=" + (googleVirtualInstalled ? "virtual" : "host-passthrough"));
                }

                ProviderInfo openHostProviderInfo = BlackBoxCore.getPackageManager()
                        .resolveContentProvider((String) auth, GET_META_DATA);
                if (openHostProviderInfo != null
                        && !googleVirtualInstalled
                        && !isMetaProviderAuthority((String) auth)
                        && AppSystemEnv.isOpenPackage(openHostProviderInfo.packageName)) {
                    // Default Samsung Health behavior should not use the phone's Samsung Account
                    // app/provider. Allow it only when the per-app fallback toggle is enabled.
                    try {
                        String callerPackage = BActivityThread.getAppPackageName();
                        if (PKG_SAMSUNG_HEALTH.equals(callerPackage)
                                && AUTH_SAMSUNG_ACCOUNT_MANAGER_PROVIDER.equals(auth)
                                && PKG_SAMSUNG_ACCOUNT.equals(openHostProviderInfo.packageName)
                                && !SamsungHealthCompat.isHostSamsungAccountFallbackEnabled(BActivityThread.getUserId(), callerPackage)) {
                            Slog.w(TAG, "Blocked open host provider for Samsung Health (fallback disabled): "
                                    + auth + " -> " + openHostProviderInfo.packageName);
                            return null;
                        }
                    } catch (Throwable ignored) {
                    }

                    content = method.invoke(who, args);
                    if (content != null) {
                        ContentProviderDelegate.update(content, (String) auth);
                    }
                    Slog.d(TAG, "Passing through open host provider: " + auth
                            + " -> " + openHostProviderInfo.packageName);
                    return content;
                }

                if (auth.equals("settings")
                        || auth.equals("media")
                        || auth.equals("telephony")
                        || (!googleVirtualInstalled
                                && (((String) auth).contains("com.google.android.gms")
                                || ((String) auth).contains("com.android.vending")
                                || ((String) auth).contains("com.google.android.gsf")
                                || auth.equals("com.google.android.gms.chimera")))
                        || auth.equals("com.huawei.android.launcher.settings")
                        || auth.equals("com.hihonor.android.launcher.settings")) {
                    content = method.invoke(who, args);
                    ContentProviderDelegate.update(content, (String) auth);
                    return content;
                } else {
                    

                    ProviderInfo providerInfo = BlackBoxCore.getBPackageManager()
                            .resolveContentProvider(
                                    (String) auth, GET_META_DATA, BActivityThread.getUserId());
                    if (providerInfo == null) {
                        // 1.3.4: virtual lane answered nothing - fail
                        // closed (null), never retry against the host.
                        DiagLog.log("getContentProvider virtual resolve FAIL auth=" + auth
                                + " caller=" + BActivityThread.getAppPackageName()
                                + " result=null");
                        return null;
                    }
                    if (googleProviderPkg != null) {
                        DiagLog.log("getContentProvider google virtual serve auth=" + auth
                                + " providerPkg=" + providerInfo.packageName
                                + " caller=" + BActivityThread.getAppPackageName());
                    }

                    
                    IBinder providerBinder = null;
                    if (BActivityThread.getAppPid() != -1) {
                        AppConfig appConfig = BlackBoxCore.getBActivityManager()
                                .initProcess(
                                        providerInfo.packageName,
                                        providerInfo.processName,
                                        BActivityThread.getUserId());
                        if (appConfig.bpid != BActivityThread.getAppPid()) {
                            providerBinder = BlackBoxCore.getBActivityManager()
                                    .acquireContentProviderClient(providerInfo);
                        }
                        args[authIndex] = ProxyManifest.getProxyAuthorities(appConfig.bpid);
                        args[getUserIndex()] = BlackBoxCore.getHostUserId();
                    }
                    if (providerBinder == null) {
                        DiagLog.log("getContentProvider virtual binder FAIL auth=" + auth
                                + " providerPkg=" + providerInfo.packageName
                                + " caller=" + BActivityThread.getAppPackageName()
                                + " result=null");
                        return null;
                    }

                    content = method.invoke(who, args);
                    Reflector.with(content).field("info").set(providerInfo);
                    Reflector.with(content)
                            .field("provider")
                            .set(
                                    new ContentProviderStub()
                                            .wrapper(
                                                    BRContentProviderNative.get().asInterface(providerBinder),
                                                    providerInfo.packageName));
                }

                return content;
            }
            return method.invoke(who, args);
        }

        protected int getAuthIndex() {
            
            if (BuildCompat.isQ()) {
                return 2;
            } else {
                return 1;
            }
        }

        protected int getUserIndex() {
            return getAuthIndex() + 1;
        }
    }

    @ProxyMethod("isBackgroundRestricted")
    public static class IsBackgroundRestricted extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            try {
                if (args != null) {
                    for (int i = 0; i < args.length; i++) {
                        if (args[i] instanceof String) {
                            String pkg = (String) args[i];
                            String hostPkg = BlackBoxCore.getHostPkg();
                            String vPkg = BActivityThread.getAppPackageName();
                            if (!TextUtils.isEmpty(pkg)
                                    && !TextUtils.isEmpty(hostPkg)
                                    && Objects.equals(pkg, vPkg)
                                    && !Objects.equals(pkg, hostPkg)) {
                                args[i] = hostPkg;
                            }
                            break;
                        }
                    }
                }
                return method.invoke(who, args);
            } catch (Throwable e) {
                Throwable cause = e.getCause() != null ? e.getCause() : e;
                if (cause instanceof IllegalArgumentException) {
                    String msg = cause.getMessage();
                    if (msg != null && msg.contains("cannot query restriction state")) {
                        Slog.w(TAG, "UID/package mismatch in isBackgroundRestricted, returning false: " + msg);
                        return false;
                    }
                }
                throw e;
            }
        }
    }

    @ProxyMethod("startService")
    public static class StartService extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Intent intent = (Intent) args[1];
            String resolvedType = (String) args[2];
            // 1.3.4: hidden Katana / disabled CustomTabs services are
            // refused before any resolution, virtual or host - a start
            // that reached either copy would run under the wrong
            // identity or resurrect the killed Custom Tabs route.
            if (isKatanaTarget(intent) && isKatanaHiddenForCaller()) {
                DiagLog.log("startService BLOCKED katana caller="
                        + BActivityThread.getAppPackageName()
                        + " " + intentSummary(intent) + " result=null (katana hidden)");
                return null;
            }
            if (isCustomTabsServiceIntent(intent) && isCustomTabsDisabledForCaller()) {
                DiagLog.log("startService BLOCKED customTabs caller="
                        + BActivityThread.getAppPackageName()
                        + " " + intentSummary(intent) + " result=null (customTabsKill)");
                return null;
            }
            ResolveInfo resolveInfo = BlackBoxCore.getBPackageManager().resolveService(intent, 0, resolvedType, BActivityThread.getUserId());
            if (resolveInfo == null) {
                // 1.3.4 fail-closed Google: virtual resolution failed, so
                // the host fallthrough would start HOST GMS/GSF/Vending.
                if (isGoogleTarget(intent)) {
                    DiagLog.log("startService BLOCKED google caller="
                            + BActivityThread.getAppPackageName()
                            + " " + intentSummary(intent)
                            + " reason=virtual-resolution-failed result=null");
                    return null;
                }
                return method.invoke(who, args);
            }
            if (isGoogleTarget(intent) || isKatanaTarget(intent)
                    || isCustomTabsServiceIntent(intent)) {
                DiagLog.log("startService virtual resolve caller="
                        + BActivityThread.getAppPackageName()
                        + " " + intentSummary(intent)
                        + " -> " + (resolveInfo.serviceInfo != null
                                ? resolveInfo.serviceInfo.packageName + "/" + resolveInfo.serviceInfo.name
                                : null));
            }

            int requireForegroundIndex = getRequireForeground();
            boolean requireForeground = false;
            if (requireForegroundIndex != -1) {
                requireForeground = (boolean) args[requireForegroundIndex];
            }
            return BlackBoxCore.getBActivityManager().startService(intent, resolvedType, requireForeground, BActivityThread.getUserId());
        }

        public int getRequireForeground() {
            if (BuildCompat.isOreo()) {
                return 3;
            }
            return -1;
        }
    }

    @ProxyMethod("stopService")
    public static class StopService extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            try {
                Intent intent = (Intent) args[1];
                String resolvedType = (String) args[2];
                
                                        
                        if (intent != null && intent.getComponent() != null) {
                            String servicePackage = intent.getComponent().getPackageName();
                            String currentPackage = BActivityThread.getAppPackageName();

                            
                            if (!servicePackage.equals(currentPackage)) {
                                Slog.w(TAG, "StopService: Attempting to stop service from different package: " +
                                        servicePackage + " (current: " + currentPackage + "), returning false");
                                return false;
                            }
                        }
                
                return BlackBoxCore.getBActivityManager().stopService(intent, resolvedType, BActivityThread.getUserId());
            } catch (SecurityException e) {
                Slog.w(TAG, "StopService: SecurityException caught, returning false", e);
                return false;
            } catch (Exception e) {
                Slog.e(TAG, "StopService: Error stopping service", e);
                return false;
            }
        }
    }

    @ProxyMethod("stopServiceToken")
    public static class StopServiceToken extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            try {
                ComponentName componentName = (ComponentName) args[0];
                IBinder token = (IBinder) args[1];
                
                                        
                        if (componentName != null) {
                            String servicePackage = componentName.getPackageName();
                            String currentPackage = BActivityThread.getAppPackageName();

                            
                            if (!servicePackage.equals(currentPackage)) {
                                Slog.w(TAG, "StopServiceToken: Attempting to stop service from different package: " +
                                        servicePackage + " (current: " + currentPackage + "), returning true");
                                return true;
                            }
                        }
                
                BlackBoxCore.getBActivityManager().stopServiceToken(componentName, token, BActivityThread.getUserId());
                return true;
            } catch (SecurityException e) {
                Slog.w(TAG, "StopServiceToken: SecurityException caught, returning true", e);
                return true;
            } catch (Exception e) {
                Slog.e(TAG, "StopServiceToken: Error stopping service token", e);
                return true;
            }
        }
    }

    @ProxyMethod("setActivityLocusContext")
    public static class SetActivityLocusContext extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            try {
                                        
                        if (args != null && args.length >= 2) {
                            String targetPackage = (String) args[1];
                            String currentPackage = BActivityThread.getAppPackageName();

                            
                            if (targetPackage != null && !targetPackage.equals(currentPackage)) {
                                Slog.w(TAG, "SetActivityLocusContext: Attempting to set locus context for different package: " +
                                        targetPackage + " (current: " + currentPackage + "), returning success");
                                return null; 
                            }
                        }
                
                
                return method.invoke(who, args);
            } catch (SecurityException e) {
                Slog.w(TAG, "SetActivityLocusContext: SecurityException caught, returning success", e);
                return null; 
            } catch (Exception e) {
                Slog.e(TAG, "SetActivityLocusContext: Error setting locus context", e);
                return null; 
            }
        }
    }

    public static Object BindServiceCommon(Object who, Method method, Object[] args,int callingPackageIndex) throws Throwable {
        Intent intentForFailClosed = null;
        try {
            Intent intent = (Intent) args[2];
            intentForFailClosed = intent;
            String resolvedType = (String) args[3];
            IServiceConnection connection = (IServiceConnection) args[4];

            
            if (intent == null) {
                Slog.w(TAG, "BindServiceCommon: Intent is null, proceeding with original call");
                return method.invoke(who, args);
            }

            

            // DevxyzClone 1.2.0 (ZiTanIOI e19bfe6): WebView renderer slots.
            // Chromium picks SandboxedProcessService indexes from 0 in every
            // process, so multiple guests collide on service 0 and the second
            // guest's WebView never gets a renderer. Offset per guest process.
            Intent remapped = WebViewRendererSlots.remapIntent(intent);
            if (remapped != null) {
                args[2] = remapped;
                intent = remapped;
            }

            

            // 1.3.4: hidden Katana / disabled CustomTabs binds are
            // refused up front (bind-fail), before virtual or host
            // resolution - see StartService for the reasoning.
            if (isKatanaTarget(intent) && isKatanaHiddenForCaller()) {
                DiagLog.log("bindService BLOCKED katana method=" + method.getName()
                        + " caller=" + BActivityThread.getAppPackageName()
                        + " " + intentSummary(intent) + " result=bind-fail (katana hidden)");
                return bindFailReturn(method);
            }
            if (isCustomTabsServiceIntent(intent) && isCustomTabsDisabledForCaller()) {
                DiagLog.log("bindService BLOCKED customTabs method=" + method.getName()
                        + " caller=" + BActivityThread.getAppPackageName()
                        + " " + intentSummary(intent) + " result=bind-fail (customTabsKill)");
                return bindFailReturn(method);
            }

            int userId = intent.getIntExtra("_B_|_UserId", -1);
            userId = userId == -1 ? BActivityThread.getUserId() : userId;
            ResolveInfo resolveInfo = BlackBoxCore.getBPackageManager().resolveService(intent, 0, resolvedType, userId);
            boolean openComponent = AppSystemEnv.isOpenPackage(intent.getComponent())
                    || isWebViewComponent(intent);
            // 1.3.4: every bind resolve decision on record (method /
            // caller / target / result), so a login bind that went host,
            // virtual, or nowhere is answerable from the DiagLog alone.
            DiagLog.log("bindService resolve method=" + method.getName()
                    + " caller=" + BActivityThread.getAppPackageName()
                    + " " + intentSummary(intent)
                    + " virtual=" + (resolveInfo != null && resolveInfo.serviceInfo != null
                            ? resolveInfo.serviceInfo.packageName + "/" + resolveInfo.serviceInfo.name
                            : null)
                    + " open=" + openComponent
                    + " webview=" + isWebViewComponent(intent));
            if (resolveInfo != null || openComponent) {
                Intent proxyIntent = BlackBoxCore.getBActivityManager().bindService(intent,
                        connection == null ? null : connection.asBinder(),
                        resolvedType,
                        userId);
                if (connection != null) {
                    if (intent.getComponent() == null && resolveInfo != null) {
                        intent.setComponent(new ComponentName(resolveInfo.serviceInfo.packageName, resolveInfo.serviceInfo.name));
                    }
                    IServiceConnection proxy = ServiceConnectionDelegate.createProxy(connection, intent);
                    args[4] = proxy;

                    WeakReference<?> weakReference = BRLoadedApkServiceDispatcherInnerConnection.get(connection).mDispatcher();
                    if (weakReference != null) {
                        BRLoadedApkServiceDispatcher.get(weakReference.get())._set_mConnection(proxy);
                    }
                }

                
                if (proxyIntent != null && proxyIntent.getComponent() != null &&
                    proxyIntent.getComponent().getPackageName().equals(BlackBoxCore.getHostPkg())) {
                    // Our virtual services are represented by ordinary host
                    // proxy services. Android rejects isolated-service instance
                    // names for those stubs, but real provider services (such as
                    // Android WebView's renderer) need the name so the system
                    // can create a separate isolated process for each client.
                    if (args.length > 6
                            && ("bindIsolatedService".equals(method.getName())
                            || "bindServiceInstance".equals(method.getName()))
                            && args[6] instanceof String) {
                        args[6] = null;
                    }
                    int userIdIndex = callingPackageIndex + 1;
                    if (userIdIndex < args.length && args[userIdIndex] instanceof Integer) {
                        int hostUserId = BlackBoxCore.getHostUserId();
                        int requestedUserId = (Integer) args[userIdIndex];
                        if (hostUserId != 0 && (requestedUserId == 0 || requestedUserId == -1)) {
                            Slog.d(TAG, "Remapping proxy service bind user " + requestedUserId
                                    + " to host profile user " + hostUserId);
                            args[userIdIndex] = hostUserId;
                        }
                    } else {
                        Slog.w(TAG, "Could not identify host user argument for " + method.getName());
                    }
                    int flagsIndex = getFlagsIndex(args);
                    if (flagsIndex >= 0) {
                        int flags = MethodParameterUtils.toInt(args[flagsIndex]);
                        flags &= ~Context.BIND_EXTERNAL_SERVICE;
                        args[flagsIndex] = flags;
                    }
                }
                args[callingPackageIndex] = BlackBoxCore.getHostPkg();

                if (proxyIntent != null) {
                    args[2] = proxyIntent;
                    return method.invoke(who, args);
                }
                // 1.3.4 fail-closed Google: the virtual/open lane
                // produced no proxy intent, so falling through would bind
                // the HOST GMS/GSF/Vending service under the host
                // identity. Refuse the bind instead.
                if (isGoogleTarget(intent)) {
                    DiagLog.log("bindService BLOCKED google method=" + method.getName()
                            + " caller=" + BActivityThread.getAppPackageName()
                            + " " + intentSummary(intent)
                            + " reason=no-virtual-proxy-intent result=bind-fail");
                    return bindFailReturn(method);
                }
            }
            // 1.3.4 fail-closed Google: virtual resolution failed and the
            // component is not open - never host-bind GMS/GSF/Vending.
            if (isGoogleTarget(intent)) {
                DiagLog.log("bindService BLOCKED google method=" + method.getName()
                        + " caller=" + BActivityThread.getAppPackageName()
                        + " " + intentSummary(intent)
                        + " reason=virtual-resolution-failed result=bind-fail");
                return bindFailReturn(method);
            }
            return method.invoke(who, args);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            Throwable failure = cause != null ? cause : e;
            Slog.e(TAG, "BindServiceCommon: Host ActivityManager bind failed", failure);
            throw failure;
        } catch (Exception e) {
            Slog.e(TAG, "BindServiceCommon: Unexpected error", e);
            // 1.3.4: the error fallthrough must not resurrect a blocked
            // lane - a Google/Katana/CustomTabs bind that threw on the
            // way here still fails closed instead of host-binding.
            if (intentForFailClosed != null
                    && (isGoogleTarget(intentForFailClosed)
                    || (isKatanaTarget(intentForFailClosed) && isKatanaHiddenForCaller())
                    || (isCustomTabsServiceIntent(intentForFailClosed)
                            && isCustomTabsDisabledForCaller()))) {
                DiagLog.log("bindService BLOCKED method=" + method.getName()
                        + " caller=" + BActivityThread.getAppPackageName()
                        + " " + intentSummary(intentForFailClosed)
                        + " reason=exception-fallthrough err=" + e.getClass().getSimpleName()
                        + " result=bind-fail");
                return bindFailReturn(method);
            }
            return method.invoke(who, args);
        }
    }

    private static int getFlagsIndex(Object[] args) {
        
        for (int i = 5; i < args.length; i++) {
            Object arg = args[i];
            if (arg instanceof Integer || arg instanceof Long) {
                return i;
            }
        }
        return -1;
    }
    @ProxyMethod("bindService")
    public static class BindService extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return BindServiceCommon(who,method,args,6);
        }

        @Override
        protected boolean isEnable() {
            return BlackBoxCore.get().isBlackProcess() || BlackBoxCore.get().isServerProcess();
        }
    }

    
    @ProxyMethod("bindServiceInstance")
    public static class bindServiceInstance extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return BindServiceCommon(who,method,args,7);
        }

        @Override
        protected boolean isEnable() {
            return BlackBoxCore.get().isBlackProcess() || BlackBoxCore.get().isServerProcess();
        }
    }

    
    @ProxyMethod("bindIsolatedService")
    public static class BindIsolatedService extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return BindServiceCommon(who,method,args,7);
        }

        @Override
        protected boolean isEnable() {
            return BlackBoxCore.get().isBlackProcess() || BlackBoxCore.get().isServerProcess();
        }
    }

    @ProxyMethod("unbindService")
    public static class UnbindService extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            IServiceConnection iServiceConnection = (IServiceConnection) args[0];
            if (iServiceConnection == null) {
                return method.invoke(who, args);
            }
            BlackBoxCore.getBActivityManager().unbindService(iServiceConnection.asBinder(), BActivityThread.getUserId());
            ServiceConnectionDelegate delegate = ServiceConnectionDelegate.getDelegate(iServiceConnection.asBinder());
            if (delegate != null) {
                args[0] = delegate;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getRunningAppProcesses")
    public static class GetRunningAppProcesses extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            RunningAppProcessInfo runningAppProcesses = BActivityManager.get().getRunningAppProcesses(BActivityThread.getAppPackageName(), BActivityThread.getUserId());
            if (runningAppProcesses == null) {
                return new ArrayList<>();
            }
            return runningAppProcesses.mAppProcessInfoList;
        }
    }

    @ProxyMethod("getServices")
    public static class GetServices extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            RunningServiceInfo runningServices = BActivityManager.get().getRunningServices(BActivityThread.getAppPackageName(), BActivityThread.getUserId());
            if (runningServices == null) {
                return new ArrayList<>();
            }
            return runningServices.mRunningServiceInfoList;
        }
    }

    @ProxyMethod("getIntentSender")
    public static class GetIntentSender extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int type = (int) args[0];
            Intent[] intents = (Intent[]) args[getIntentsIndex(args)];
            MethodParameterUtils.replaceFirstAppPkg(args);

            int hostUserId = BlackBoxCore.getHostUserId();
            if (hostUserId != 0 && args.length > 0 && args[args.length - 1] instanceof Integer) {
                int userId = (int) args[args.length - 1];
                if (userId == 0 || userId == -1) {
                    args[args.length - 1] = hostUserId;
                }
            }

            for (int i = 0; i < intents.length; i++) {
                Intent intent = intents[i];
                switch (type) {
                    case ActivityManagerCompat.INTENT_SENDER_ACTIVITY:
                        Intent shadow = new Intent();
                        shadow.setComponent(new ComponentName(BlackBoxCore.getHostPkg(), ProxyManifest.getProxyPendingActivity(BActivityThread.getAppPid())));
                        ProxyPendingRecord.saveStub(shadow, intent, BActivityThread.getUserId());
                        intents[i] = shadow;
                        break;
                }
            }
            IInterface invoke = (IInterface) method.invoke(who, args);
            if (invoke != null) {
                String[] packagesForUid = BPackageManager.get().getPackagesForUid(BActivityThread.getCallingBUid());
                if (packagesForUid.length < 1) {
                    packagesForUid = new String[]{BlackBoxCore.getHostPkg()};
                }
                BlackBoxCore.getBActivityManager().getIntentSender(invoke.asBinder(), packagesForUid[0], BActivityThread.getCallingBUid());
            }
            return invoke;
        }

        private int getIntentsIndex(Object[] args) {
            for (int i = 0; i < args.length; i++) {
                if (args[i] instanceof Intent[]) {
                    return i;
                }
            }
            if (BuildCompat.isR()) {
                return 6;
            } else {
                return 5;
            }
        }
    }

    @ProxyMethod("getPackageForIntentSender")
    public static class getPackageForIntentSender extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            IInterface invoke = (IInterface) args[0];
            return BlackBoxCore.getBActivityManager().getPackageForIntentSender(invoke.asBinder());
        }
    }

    @ProxyMethod("getUidForIntentSender")
    public static class getUidForIntentSender extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            IInterface invoke = (IInterface) args[0];
            return BlackBoxCore.getBActivityManager().getUidForIntentSender(invoke.asBinder());
        }
    }

    @ProxyMethod("getIntentSenderWithSourceToken")
    public static class GetIntentSenderWithSourceToken extends GetIntentSender {
    }

    @ProxyMethod("getIntentSenderWithFeature")
    public static class GetIntentSenderWithFeature extends GetIntentSender {
    }

    @ProxyMethod("broadcastIntentWithFeature")
    public static class BroadcastIntentWithFeature extends BroadcastIntent {
    }

    @ProxyMethod("broadcastIntent")
    public static class BroadcastIntent extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int hostUserId = BlackBoxCore.getHostUserId();
            if (hostUserId != 0 && args != null && args.length > 0) {
                int lastIndex = args.length - 1;
                if (args[lastIndex] instanceof Integer) {
                    int userId = (int) args[lastIndex];
                    if (userId == 0) {
                        args[lastIndex] = hostUserId;
                    }
                }
            }

            int intentIndex = getIntentIndex(args);
            Intent intent = (Intent) args[intentIndex];
            String resolvedType = (String) args[intentIndex + 1];
            Intent proxyIntent = BlackBoxCore.getBActivityManager().sendBroadcast(intent, resolvedType, BActivityThread.getUserId());
            if (proxyIntent != null) {
                proxyIntent.setExtrasClassLoader(BActivityThread.getApplication().getClassLoader());
                ProxyBroadcastRecord.saveStub(proxyIntent, intent, BActivityThread.getUserId());
                args[intentIndex] = proxyIntent;
            }
            
            for (int i = 0; i < args.length; i++) {
                Object o = args[i];
                if (o instanceof String[]) {
                    args[i] = null;
                }
            }
            return method.invoke(who, args);
        }

        int getIntentIndex(Object[] args) {
            for (int i = 0; i < args.length; i++) {
                Object arg = args[i];
                if (arg instanceof Intent) {
                    return i;
                }
            }
            return 1;
        }
    }

    @ProxyMethod("unregisterReceiver")
    public static class unregisterReceiver extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("finishReceiver")
    public static class finishReceiver extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("publishService")
    public static class PublishService extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("peekService")
    public static class PeekService extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceLastAppPkg(args);
            Intent intent = (Intent) args[0];
            String resolvedType = (String) args[1];
            IBinder peek = BlackBoxCore.getBActivityManager().peekService(intent, resolvedType, BActivityThread.getUserId());
            return peek;
        }
    }

    
    @ProxyMethod("sendIntentSender")
    public static class SendIntentSender extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return 0;
        }
    }

    
    @ProxyMethod("registerReceiverWithFeature")
    public static class RegisterReceiverWithFeature extends MethodHook{
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceFirstAppPkg(args);

            int hostUserId = BlackBoxCore.getHostUserId();
            int userIdIndex = getUserIdIndex();
            if (hostUserId != 0 && userIdIndex >= 0 && userIdIndex < args.length && args[userIdIndex] instanceof Integer) {
                int userId = (int) args[userIdIndex];
                if (userId == 0 || userId == -1) {
                    args[userIdIndex] = hostUserId;
                }
            }

            int receiverIndex = getReceiverIndex();
            if (args[receiverIndex] != null) {
                IIntentReceiver intentReceiver = (IIntentReceiver) args[receiverIndex];
                IIntentReceiver proxy = InnerReceiverDelegate.createProxy(intentReceiver);

                WeakReference<?> weakReference = BRLoadedApkReceiverDispatcherInnerReceiver.get(intentReceiver).mDispatcher();
                if (weakReference != null) {
                    BRLoadedApkReceiverDispatcher.get(weakReference.get())._set_mIIntentReceiver(proxy);
                }

                args[receiverIndex] = proxy;
            }
            
            if (args[getPermissionIndex()] != null) {
                args[getPermissionIndex()] = null;
            }

            if (BuildCompat.isU()) {
                int flagsIndex = args.length - 1;
                int flags = (int)args[flagsIndex];
                if((flags & RECEIVER_NOT_EXPORTED) == 0 && (flags & RECEIVER_EXPORTED) == 0){
                    flags |= RECEIVER_NOT_EXPORTED;
                }
                args[flagsIndex] = flags;
            }

            return method.invoke(who, args);
        }

        public int getReceiverIndex() {
            if (BuildCompat.isS()) {
                return 4;
            }
            return 3;
        }

        public int getPermissionIndex() {
            if (BuildCompat.isS()) {
                return 6;
            }
            return 5;
        }

        public int getUserIdIndex() {
            return getPermissionIndex() + 1;
        }
    }

    
    @ProxyMethod("registerReceiver")
    public static class RegisterReceiver extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceFirstAppPkg(args);
            int receiverIndex = 2;
            if (args[receiverIndex] != null) {
                IIntentReceiver intentReceiver = (IIntentReceiver) args[receiverIndex];
                IIntentReceiver proxy = InnerReceiverDelegate.createProxy(intentReceiver);

                WeakReference<?> weakReference = BRLoadedApkReceiverDispatcherInnerReceiver.get(intentReceiver).mDispatcher();
                if (weakReference != null) {
                    BRLoadedApkReceiverDispatcher.get(weakReference.get())._set_mIIntentReceiver(proxy);
                }

                args[receiverIndex] = proxy;
            }
            int permissionIndex = 4;
            
            if (args[permissionIndex] != null) {
                args[permissionIndex] = null;
            }

            int hostUserId = BlackBoxCore.getHostUserId();
            int userIdIndex = permissionIndex + 1;
            if (hostUserId != 0 && userIdIndex < args.length && args[userIdIndex] instanceof Integer) {
                int userId = (int) args[userIdIndex];
                if (userId == 0 || userId == -1) {
                    args[userIdIndex] = hostUserId;
                }
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("grantUriPermission")
    public static class GrantUriPermission extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceLastUid(args);
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("setServiceForeground")
    public static class setServiceForeground extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            
            
            for (int i = args.length - 1; i >= 0; i--) {
                if (args[i] instanceof Integer) {
                    args[i] = 0; 
                    break;
                }
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("updateServiceGroup")
    public static class UpdateServiceGroup extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) {
            // Virtual service bindings are tracked by BlackBox, not the host AMS.
            // Forwarding host-side group updates can fail with
            // "Could not find connection for BinderProxy" on Android 16.
            return null;
        }
    }

    @ProxyMethod("getHistoricalProcessExitReasons")
    public static class getHistoricalProcessExitReasons extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return ParceledListSliceCompat.create(new ArrayList<>());
        }
    }

    @ProxyMethod("getCurrentUser")
    public static class getCurrentUser extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Object blackBox = BRUserInfo.get()._new(BActivityThread.getUserId(), "BlackBox", BRUserInfo.get().FLAG_PRIMARY());
            return blackBox;
        }
    }

    @ProxyMethod("checkPermission")
    public static class checkPermission extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceLastUid(args);
            String permission = (String) args[0];
            if (permission.equals(Manifest.permission.ACCOUNT_MANAGER)
                    || permission.equals(Manifest.permission.SEND_SMS)) {
                return PackageManager.PERMISSION_GRANTED;
            }
            
            
            // DevxyzClone 1.1.7 (STUDY-RESEARCH-GAPS Lead A / PR #48 port):
            // the network branch the merged PR #48 removed from this hook -
            // without it an AMS-level checkPermission(INTERNET, ...) from a
            // guest falls through to the real service and can deny, the
            // documented WebView ERR_CACHE_MISS / blockedNetworkLoads cause
            // on Android 15/16 for this engine lineage.
            if (isNetworkPermission(permission)) {
                Slog.d(TAG, "ActivityManager checkPermission: Granting network permission: " + permission);
                diagNetGrantOnce("checkPermission(AMS)", permission);
                return PackageManager.PERMISSION_GRANTED;
            }
            
            
            if (isAudioPermission(permission)) {
                Slog.d(TAG, "ActivityManager checkPermission: Granting audio permission: " + permission);
                DiagLog.log("checkPermission AUDIO granted perm=" + permission);
                return PackageManager.PERMISSION_GRANTED;
            }

            
            if (isStorageOrMediaPermission(permission)) {
                Slog.d(TAG, "ActivityManager checkPermission: Granting storage/media permission: " + permission);
                DiagLog.log("checkPermission STORAGE granted perm=" + permission);
                return PackageManager.PERMISSION_GRANTED;
            }
            
            return method.invoke(who, args);
        }
    }

    
    // DevxyzClone 1.1.7 (STUDY-RESEARCH-GAPS Lead A / PR #48 port):
    // the device-aware twin of checkPermission above, also removed from
    // upstream by the merged PR #48. The proxy framework matches hooks by
    // method name, so the permission is located by scanning the args for
    // a network permission string rather than assuming an AIDL argument
    // position; non-network calls are forwarded with their args
    // forwarded after value-matched uid mapping (1.2.0, ZiTanIOI ed61551):
    // only args equal to the virtual uid are rewritten, so the trailing
    // deviceId/userId int is never corrupted. (Merge note: base49
    // MethodParameterUtils has no replaceAppUid and this merge edits only
    // this file, so the value-matched mapping is inlined below.)
    @ProxyMethod("checkPermissionForDevice")
    public static class checkPermissionForDevice extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (args != null) {
                for (Object arg : args) {
                    if (arg instanceof String && isNetworkPermission((String) arg)) {
                        Slog.d(TAG, "ActivityManager checkPermissionForDevice: Granting network permission: " + arg);
                        diagNetGrantOnce("checkPermissionForDevice(AMS)", arg);
                        return PackageManager.PERMISSION_GRANTED;
                    }
                }
            }
            replaceAppUidValueMatched(args);
            return method.invoke(who, args);
        }
    }

    // DevxyzClone 1.1.7 (STUDY-RESEARCH-GAPS Lead A / PR #48 port):
    // the network permission set the PR's isNetworkPermission() helper
    // granted for virtual apps.
    private static boolean isNetworkPermission(String permission) {
        if (permission == null) return false;
        return permission.equals(Manifest.permission.INTERNET)
                || permission.equals(Manifest.permission.ACCESS_NETWORK_STATE)
                || permission.equals(Manifest.permission.ACCESS_WIFI_STATE)
                || permission.equals(Manifest.permission.CHANGE_NETWORK_STATE)
                || permission.equals(Manifest.permission.CHANGE_WIFI_STATE)
                || permission.equals(Manifest.permission.CHANGE_WIFI_MULTICAST_STATE);
    }

    // DevxyzClone merge: local copy of ours121 MethodParameterUtils
    // .replaceAppUid (absent in base49; see checkPermissionForDevice note).
    private static void replaceAppUidValueMatched(Object[] args) {
        if (args == null) {
            return;
        }
        int uid = BActivityThread.getBUid();
        for (int i = 0; i < args.length; i++) {
            if (args[i] instanceof Integer && (Integer) args[i] == uid) {
                args[i] = BlackBoxCore.getHostUid();
            }
        }
    }

    private static boolean isAudioPermission(String permission) {
        if (permission == null) return false;
        return permission.equals(Manifest.permission.RECORD_AUDIO)
                || permission.equals(Manifest.permission.CAPTURE_AUDIO_OUTPUT)
                || permission.equals(Manifest.permission.MODIFY_AUDIO_SETTINGS)
                || permission.equals("android.permission.FOREGROUND_SERVICE_MICROPHONE")
                || permission.equals("android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION")
                || permission.equals("android.permission.FOREGROUND_SERVICE_CAMERA")
                || permission.equals("android.permission.FOREGROUND_SERVICE_LOCATION")
                || permission.equals("android.permission.FOREGROUND_SERVICE_HEALTH")
                || permission.equals("android.permission.FOREGROUND_SERVICE_DATA_SYNC")
                || permission.equals("android.permission.FOREGROUND_SERVICE_SPECIAL_USE")
                || permission.equals("android.permission.FOREGROUND_SERVICE_SYSTEM_EXEMPTED")
                || permission.equals("android.permission.FOREGROUND_SERVICE_PHONE_CALL")
                || permission.equals("android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE");
    }

    @ProxyMethod("checkUriPermission")
    public static class checkUriPermission extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return PERMISSION_GRANTED;
        }
    }

    
    private static boolean isStorageOrMediaPermission(String permission) {
        if (permission == null) return false;
        if (permission.equals(Manifest.permission.READ_EXTERNAL_STORAGE)
                || permission.equals(Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
            return true;
        }
        if (permission.equals(Manifest.permission.READ_MEDIA_AUDIO)
                || permission.equals(Manifest.permission.READ_MEDIA_VIDEO)
                || permission.equals(Manifest.permission.READ_MEDIA_IMAGES)
                || permission.equals("android.permission.READ_MEDIA_VISUAL")
                || permission.equals("android.permission.READ_MEDIA_AURAL")
                || permission.equals(Manifest.permission.ACCESS_MEDIA_LOCATION)) {
            return true;
        }
        if (permission.equals("android.permission.READ_MEDIA_AUDIO_USER_SELECTED")
                || permission.equals("android.permission.READ_MEDIA_VIDEO_USER_SELECTED")
                || permission.equals("android.permission.READ_MEDIA_IMAGES_USER_SELECTED")
                || permission.equals("android.permission.READ_MEDIA_VISUAL_USER_SELECTED")
                || permission.equals("android.permission.READ_MEDIA_AURAL_USER_SELECTED")) {
                return true;
        }
        return false;
    }

    
    @ProxyMethod("setTaskDescription")
    public static class SetTaskDescription extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ActivityManager.TaskDescription td = (ActivityManager.TaskDescription) args[1];
            args[1] = TaskDescriptionCompat.fix(td);
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("setRequestedOrientation")
    public static class setRequestedOrientation extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            try {
                return method.invoke(who, args);
            } catch (Throwable e) {
                e.printStackTrace();
            }
            return 0;
        }
    }

    @ProxyMethod("registerUidObserver")
    public static class registerUidObserver extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return 0;
        }
    }

    @ProxyMethod("unregisterUidObserver")
    public static class unregisterUidObserver extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return 0;
        }
    }

    @ProxyMethod("updateConfiguration")
    public static class updateConfiguration extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return 0;
        }
    }
}
