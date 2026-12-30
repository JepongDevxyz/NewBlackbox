package top.niunaijun.blackbox.fake.service;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.util.Log;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import black.android.app.BRActivityThread;
import black.android.app.BRContextImpl;
import black.android.app.ContextImpl;
import black.android.content.pm.BRPackageManager;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.core.env.AppSystemEnv;
import top.niunaijun.blackbox.core.env.SamsungHealthCompat;
import top.niunaijun.blackbox.fake.FakeCore;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;
import top.niunaijun.blackbox.fake.service.base.PkgMethodProxy;
import top.niunaijun.blackbox.fake.service.base.ValueMethodProxy;
import top.niunaijun.blackbox.media.BlackBoxMediaContract;
import top.niunaijun.blackbox.utils.DiagLog;
import top.niunaijun.blackbox.utils.MethodParameterUtils;
import top.niunaijun.blackbox.utils.Reflector;
import top.niunaijun.blackbox.utils.Slog;
import top.niunaijun.blackbox.utils.compat.BuildCompat;
import top.niunaijun.blackbox.utils.compat.ParceledListSliceCompat;


public class IPackageManagerProxy extends BinderInvocationStub {
    public static final String TAG = "PackageManagerStub";

    // ===== DevxyzClone Facebook/Meta stack (ported from the frozen
    // Blacks-BlackBox fork, rounds 2/4/7 + 1.0.10) =====
    // Facebook SDKs inside a clone prefer the native Katana flow when the
    // real Facebook app is visible; that flow validates the CALLING app
    // from OUTSIDE the container, where the caller is the host's proxy
    // activity, so the key hash Facebook computes is the host's and login
    // is rejected ("Invalid key hash" / "Something went wrong"). When
    // Katana is invisible, SDKs fall back to the web dialog flow, which
    // ActivityManagerCommonProxy rewrites into the in-container
    // OAuthWebActivity. The cloned Facebook app itself still sees itself
    // (caller == katana), and the host process is unaffected
    // (caller == host).
    //
    // DevxyzClone 1.1.1 (native Katana route; see STUDY-KATANA-NATIVE):
    // the hiding above exists to keep SDKs off the REAL Facebook app.
    // When Katana itself is CLONED into the caller's virtual user, the
    // native flow never leaves the container: launches are named with
    // the guest's own package (ActivityManagerCommonProxy) and Katana
    // validates the caller from the virtual registry, which answers
    // with the caller's genuine signatures - the exact property the
    // Dual Space-style route relies on. So for non-Meta callers the
    // gate below now lifts when Katana is cloned (native route), and
    // stays exactly as in 1.1.0 when it is not (OAuth WebView route,
    // Custom Tabs still killed, no fallthrough to the real app). Meta's
    // own apps (Muse / Messenger / FB Lite) are caller-keyed OUT of the
    // lift: their Family SSO probes keep the 1.1.0 hidden/blocked
    // behavior in every state, and IActivityManagerProxy's Meta
    // provider block is unchanged.
    private static final String PKG_FACEBOOK_KATANA = "com.facebook.katana";
    private static final String PKG_FACEBOOK_ORCA = "com.facebook.orca";
    private static final String PKG_FACEBOOK_WAKIZASHI = "com.facebook.wakizashi";
    private static final String PKG_FACEBOOK_AURA = "com.facebook.aura";
    // DevxyzClone 1.1.6 (STUDY-WEB-ROUTE §3.1): Mobile Legends is
    // force-routed to the web OAuth route. The native Katana route
    // failed on-device for this caller in 1.1.2-1.1.5 despite the
    // delivery fixes (D1-D4) and the Katana-side fixes, while the web
    // route carries no Katana-side validation at all and its return
    // runs entirely through container-owned components. Caller-keyed,
    // in the same style as the Meta-family protection above: for this
    // caller the native route is never active. Mirrored in
    // ActivityManagerCommonProxy and IActivityManagerProxy - keep the
    // three predicate copies in lockstep.
    private static final String PKG_FORCE_WEB_ROUTE = "com.mobile.legends";
    private static final String ACTION_CUSTOM_TABS_SERVICE = "android.support.customtabs.action.CustomTabsService";

    // ===== base49 (Black00Z 4.9) Samsung Health privacy stack =====
    // Samsung Account (com.osp.app.signin) is an open package (see
    // AppSystemEnv), so without this gate a cloned Samsung Health's SaSDK
    // resolves straight into the HOST Samsung Account app. Privacy-first:
    // hide it from Samsung Health callers unless the explicit per-app
    // host-fallback toggle (SamsungHealthCompat) is enabled. Caller-keyed
    // exactly like the Katana gate above; no other caller is affected.
    private static final String PKG_SAMSUNG_HEALTH = "com.sec.android.app.shealth";
    private static final String PKG_SAMSUNG_ACCOUNT = "com.osp.app.signin";

    private static boolean shouldHideHostSamsungAccountForSamsungHealth(String queriedPackageName) {
        if (!PKG_SAMSUNG_ACCOUNT.equals(queriedPackageName)) {
            return false;
        }
        return shouldHideHostSamsungAccountForSamsungHealthCaller();
    }

    private static boolean shouldHideHostSamsungAccountForSamsungHealth(Intent intent) {
        if (intent == null) {
            return false;
        }
        try {
            String targetPackage = intent.getPackage();
            if (targetPackage == null) {
                ComponentName cn = intent.getComponent();
                if (cn != null) {
                    targetPackage = cn.getPackageName();
                }
            }
            return shouldHideHostSamsungAccountForSamsungHealth(targetPackage);
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean shouldHideHostSamsungAccountForSamsungHealthCaller() {
        try {
            String callerPackage = BActivityThread.getAppPackageName();
            if (!PKG_SAMSUNG_HEALTH.equals(callerPackage)) {
                return false;
            }
            int userId = BActivityThread.getUserId();
            return !SamsungHealthCompat.isHostSamsungAccountFallbackEnabled(userId, callerPackage);
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static List<ResolveInfo> filterOutSamsungAccountActivities(List<ResolveInfo> resolves) {
        if (resolves == null || resolves.isEmpty()) {
            return resolves;
        }
        ArrayList<ResolveInfo> filtered = new ArrayList<>(resolves.size());
        for (ResolveInfo ri : resolves) {
            if (ri == null) {
                continue;
            }
            ActivityInfo ai = ri.activityInfo;
            if (ai != null && PKG_SAMSUNG_ACCOUNT.equals(ai.packageName)) {
                continue;
            }
            filtered.add(ri);
        }
        return filtered;
    }

    // Merge adaptation of the base49 activity filter for service queries
    // (base49 had no queryIntentServices/resolveService Samsung gate; the
    // same caller-keyed hiding is applied there so an implicit service
    // query cannot leak the host Samsung Account either).
    private static List<ResolveInfo> filterOutSamsungAccountServices(List<ResolveInfo> resolves) {
        if (resolves == null || resolves.isEmpty()) {
            return resolves;
        }
        ArrayList<ResolveInfo> filtered = new ArrayList<>(resolves.size());
        for (ResolveInfo ri : resolves) {
            if (ri == null) {
                continue;
            }
            ServiceInfo si = ri.serviceInfo;
            if (si != null && PKG_SAMSUNG_ACCOUNT.equals(si.packageName)) {
                continue;
            }
            filtered.add(ri);
        }
        return filtered;
    }

    private static boolean shouldHideFacebookApp(String queriedPackageName) {
        if (!PKG_FACEBOOK_KATANA.equals(queriedPackageName)) {
            return false;
        }
        return isFacebookAppHiddenFromCurrentApp();
    }

    private static boolean shouldHideFacebookApp(Intent intent) {
        if (intent == null) {
            return false;
        }
        try {
            String targetPackage = intent.getPackage();
            if (targetPackage == null) {
                ComponentName cn = intent.getComponent();
                if (cn != null) {
                    targetPackage = cn.getPackageName();
                }
            }
            return shouldHideFacebookApp(targetPackage);
        } catch (Throwable ignored) {
        }
        return false;
    }

    // DevxyzClone 1.1.1: Meta's own apps keep the 1.1.0 hidden/blocked
    // behavior as CALLERS in every state (their Family SSO probes are
    // what the hiding protects against; see the header comment). Muse
    // (com.facebook.aura) is the proven case; Orca/Wakizashi callers are
    // kept on the same side of the line for the same reason.
    private static boolean isMetaFamilyCaller(String callerPackage) {
        return PKG_FACEBOOK_AURA.equals(callerPackage)
                || PKG_FACEBOOK_ORCA.equals(callerPackage)
                || PKG_FACEBOOK_WAKIZASHI.equals(callerPackage);
    }

    // DevxyzClone 1.1.1: is Katana installed INSIDE the container for
    // this virtual user (a clone), as opposed to merely present on the
    // real device? Only the clone counts - the native route runs
    // entirely against the cloned app (STUDY-KATANA-NATIVE condition A).
    private static boolean isKatanaClonedForUser(int userId) {
        try {
            return BlackBoxCore.getBPackageManager()
                    .isInstalled(PKG_FACEBOOK_KATANA, userId);
        } catch (Throwable ignored) {
        }
        return false;
    }

    // DevxyzClone 1.1.1: the native Katana route is active for the
    // current caller exactly when the caller is an ordinary clone app
    // (not Katana itself, not the host, not a Meta-family caller) AND
    // Katana is cloned into the caller's virtual user. This single
    // predicate drives the IPM gate, the Custom Tabs decoupling and
    // (mirrored) the ActivityManagerCommonProxy launch block, so the
    // three can never drift into the incoherent visible-but-
    // unlaunchable state the study warns about.
    private static boolean isKatanaNativeRouteActive() {
        try {
            String callerPackage = BActivityThread.getAppPackageName();
            if (callerPackage == null
                    || PKG_FACEBOOK_KATANA.equals(callerPackage)
                    || callerPackage.equals(BlackBoxCore.getHostPkg())
                    || PKG_FORCE_WEB_ROUTE.equals(callerPackage)
                    || isMetaFamilyCaller(callerPackage)) {
                return false;
            }
            return isKatanaClonedForUser(BActivityThread.getUserId());
        } catch (Throwable ignored) {
        }
        return false;
    }

    // DevxyzClone 1.1.1: the Custom Tabs kill guards the WebView OAuth
    // return seam (STUDY-ML-FB-RETURN), so it is keyed to the OAuth
    // route being in play for this caller - NOT to Katana visibility.
    // It stays active for every clone caller on the OAuth route (Katana
    // not cloned, or a Meta-family caller) and lifts only when the
    // native route above is active, where Custom Tabs plays no part.
    // Host/Katana processes keep their 1.1.0 no-kill behavior.
    private static boolean isCustomTabsDisabledInClone() {
        try {
            String callerPackage = BActivityThread.getAppPackageName();
            if (callerPackage == null
                    || PKG_FACEBOOK_KATANA.equals(callerPackage)
                    || callerPackage.equals(BlackBoxCore.getHostPkg())) {
                return false;
            }
            return !isKatanaNativeRouteActive();
        } catch (Throwable ignored) {
        }
        return false;
    }

    // DevxyzClone 1.1.1 diagnostics: emit the Katana visibility decision
    // once per (caller, decision, reason) per process, so the DiagLog
    // shows which route each app was on without flooding on every PM
    // call. The per-process statics are fine: each clone runs its own
    // copy of this class.
    private static volatile String sLastKatanaVisibilityKey;

    private static void diagKatanaVisibility(String callerPackage, boolean hidden, String reason) {
        try {
            String key = callerPackage + "|" + hidden + "|" + reason;
            if (key.equals(sLastKatanaVisibilityKey)) {
                return;
            }
            sLastKatanaVisibilityKey = key;
            diagLog("katanaVisibility caller=" + callerPackage
                    + " katana=" + (hidden ? "hidden" : "visible")
                    + " reason=" + reason);
        } catch (Throwable ignored) {
        }
    }

    private static boolean isFacebookAppHiddenFromCurrentApp() {
        try {
            String callerPackage = BActivityThread.getAppPackageName();
            if (callerPackage == null
                    || PKG_FACEBOOK_KATANA.equals(callerPackage)
                    || callerPackage.equals(BlackBoxCore.getHostPkg())) {
                return false;
            }
            // DevxyzClone 1.1.1: caller-keyed protection - Meta-family
            // callers (Muse above all) stay hidden in every state.
            if (isMetaFamilyCaller(callerPackage)) {
                diagKatanaVisibility(callerPackage, true, "meta-caller");
                return true;
            }
            // DevxyzClone 1.1.6: ML is hidden in every state too, but
            // by force-routing to the web OAuth route (see
            // PKG_FORCE_WEB_ROUTE), not by the route check below -
            // give it its own reason so the DiagLog does not claim
            // Katana is merely not cloned for this caller.
            if (PKG_FORCE_WEB_ROUTE.equals(callerPackage)) {
                diagKatanaVisibility(callerPackage, true, "ml-web-forced");
                return true;
            }
            // DevxyzClone 1.1.1: coherent un-hide gated on Katana being
            // cloned into this caller's virtual user (condition A).
            if (isKatanaNativeRouteActive()) {
                diagKatanaVisibility(callerPackage, false, "katana-cloned");
                return false;
            }
            diagKatanaVisibility(callerPackage, true, "katana-not-cloned");
            return true;
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean isMetaPackage(String pkg) {
        return PKG_FACEBOOK_KATANA.equals(pkg) || PKG_FACEBOOK_ORCA.equals(pkg)
                || PKG_FACEBOOK_WAKIZASHI.equals(pkg);
    }

    private static boolean isMetaProviderAuthority(String authority) {
        return authority != null && (authority.startsWith(PKG_FACEBOOK_KATANA)
                || authority.startsWith(PKG_FACEBOOK_ORCA)
                || authority.startsWith(PKG_FACEBOOK_WAKIZASHI));
    }

    // Is this intent a PackageManager probe for a Facebook Login redirect
    // URI (fb<appid>://authorize or fbconnect://cct.<package>)? The SDK's
    // Validate.hasCustomTabRedirectActivity runs exactly this query.
    // Since 1.0.10 these probes are answered truthfully by the virtual
    // registry (hiding them made the SDK conclude NO login handler
    // exists); the predicate now only drives DiagLog lines.
    private static boolean isFacebookRedirectQuery(Intent intent) {
        if (intent == null || !isFacebookAppHiddenFromCurrentApp()) {
            return false;
        }
        try {
            android.net.Uri data = intent.getData();
            if (data == null) {
                return false;
            }
            String scheme = data.getScheme();
            if (scheme == null) {
                return false;
            }
            if (scheme.length() > 2 && scheme.charAt(0) == 'f'
                    && scheme.charAt(1) == 'b' && Character.isDigit(scheme.charAt(2))) {
                return true;
            }
            if ("fbconnect".equals(scheme)) {
                String host = data.getHost();
                return host != null && host.startsWith("cct.");
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean isCustomTabsServiceIntent(Intent intent) {
        return intent != null && ACTION_CUSTOM_TABS_SERVICE.equals(intent.getAction());
    }

    private static boolean shouldHideFacebookService(Intent intent) {
        if (intent == null) {
            return false;
        }
        if (shouldHideFacebookApp(intent)) {
            return true;
        }
        try {
            String act = intent.getAction();
            return act != null && (act.startsWith("com.facebook.katana.")
                    || act.startsWith("com.facebook.platform."))
                    && isFacebookAppHiddenFromCurrentApp();
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static List<ResolveInfo> filterOutFacebookServices(List<ResolveInfo> resolves) {
        if (resolves == null || resolves.isEmpty()) {
            return resolves;
        }
        ArrayList<ResolveInfo> filtered = new ArrayList<>(resolves.size());
        for (ResolveInfo ri : resolves) {
            if (ri == null) {
                continue;
            }
            ServiceInfo si = ri.serviceInfo;
            if (si != null && PKG_FACEBOOK_KATANA.equals(si.packageName)) {
                continue;
            }
            filtered.add(ri);
        }
        return filtered;
    }

    private static List<ResolveInfo> filterOutFacebookActivities(List<ResolveInfo> resolves) {
        if (resolves == null || resolves.isEmpty()) {
            return resolves;
        }
        ArrayList<ResolveInfo> filtered = new ArrayList<>(resolves.size());
        for (ResolveInfo ri : resolves) {
            if (ri == null) {
                continue;
            }
            ActivityInfo ai = ri.activityInfo;
            if (ai != null && PKG_FACEBOOK_KATANA.equals(ai.packageName)) {
                continue;
            }
            filtered.add(ri);
        }
        return filtered;
    }

    // DevxyzClone diagnostics: one line per relevant PackageManager event
    // inside cloned apps, into the shared DiagLog sink, so the exact
    // identity answers given to SDKs can be inspected after a phone test.
    private static void diagLog(String msg) {
        DiagLog.log(msg);
    }

    // DevxyzClone 1.3.2 (fix 9): network-permission grant answers logged
    // ONCE per process per entry point - the old every-call DiagLog was
    // file IO on a hot path and buried the login evidence.
    private static final java.util.Set<String> sNetGrantLogged =
            java.util.Collections.synchronizedSet(new java.util.HashSet<String>());

    private static void diagNetGrantOnce(String entry, String permission, String pkg) {
        if (sNetGrantLogged.add(entry + "|" + permission)) {
            diagLog(entry + " NET granted perm=" + permission + " pkg=" + pkg
                    + " caller=" + BlackBoxCore.getAppPackageName());
        }
    }

    // DevxyzClone 1.3.2 (fix 7): WebView provider packages pass through
    // to the host PM. The open list names Google/AOSP/Huawei providers,
    // but Honor/MagicOS ships its own (name contains "webview"); hiding
    // it makes WebView provider resolution fail inside clones.
    private static boolean isWebViewProviderPackage(String packageName) {
        return packageName != null
                && packageName.toLowerCase().contains("webview");
    }

    // DevxyzClone 1.3.2 (fix 7 evidence): log the visibility answer for
    // app-to-app login targets ONCE per process per package. Visibility
    // itself is NOT changed this round - this is next round's evidence.
    private static final java.util.Set<String> sProbeLogged =
            java.util.Collections.synchronizedSet(new java.util.HashSet<String>());

    private static void diagProbeAnswer(String packageName, boolean visible, String via) {
        if (packageName == null) {
            return;
        }
        if (!("com.whatsapp".equals(packageName)
                || "com.zhiliaoapp.musically".equals(packageName)
                || "com.ss.android.ugc.trill".equals(packageName)
                || "com.vkontakte.android".equals(packageName)
                || "com.google.android.gms".equals(packageName))) {
            return;
        }
        if (sProbeLogged.add(packageName + "|" + via)) {
            diagLog("pmProbe caller=" + BlackBoxCore.getAppPackageName()
                    + " q=" + packageName
                    + " answer=" + (visible ? "visible" : "hidden")
                    + " via=" + via);
        }
    }

    private static String diagKeyHash(android.content.pm.Signature[] sigs) {
        if (sigs == null || sigs.length == 0) {
            return "none";
        }
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-1");
            byte[] digest = md.digest(sigs[0].toByteArray());
            return android.util.Base64.encodeToString(digest, android.util.Base64.NO_WRAP);
        } catch (Throwable t) {
            return "err";
        }
    }

    private static String diagSigningInfoHash(android.content.pm.SigningInfo si) {
        if (si == null) {
            return "none";
        }
        try {
            return diagKeyHash(si.getApkContentsSigners());
        } catch (Throwable t) {
            return "err";
        }
    }

    private static boolean diagIsFacebookIntent(Intent intent) {
        if (intent == null) {
            return false;
        }
        try {
            StringBuilder sb = new StringBuilder();
            if (intent.getPackage() != null) {
                sb.append(intent.getPackage()).append(' ');
            }
            if (intent.getComponent() != null) {
                sb.append(intent.getComponent().flattenToShortString()).append(' ');
            }
            if (intent.getAction() != null) {
                sb.append(intent.getAction()).append(' ');
            }
            if (intent.getDataString() != null) {
                sb.append(intent.getDataString());
            }
            String s = sb.toString().toLowerCase();
            return s.contains("facebook") || s.contains("katana") || s.contains("customtab");
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static String diagIntentSummary(Intent intent) {
        try {
            return "pkg=" + intent.getPackage()
                    + " cmp=" + (intent.getComponent() != null ? intent.getComponent().flattenToShortString() : null)
                    + " act=" + intent.getAction()
                    // 1.3.2: scheme+host only, never the full data URL.
                    + " data=" + (intent.getData() != null
                            ? intent.getData().getScheme() + "://" + intent.getData().getHost()
                            : null);
        } catch (Throwable t) {
            return "err";
        }
    }

    public IPackageManagerProxy() {
        super(BRActivityThread.get().sPackageManager().asBinder());
    }

    @Override
    protected Object getWho() {
        return BRActivityThread.get().sPackageManager();
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        // DevxyzClone 1.3.2: every step guarded independently. The old
        // unguarded disableApplicationInfoCache() could throw AFTER
        // sPackageManager/service replacement went live, leaving a
        // hook-less poison proxy (see ClassInvocationStub).
        try {
            BRActivityThread.get()._set_sPackageManager(proxyInvocation);
        } catch (Throwable t) {
            diagLog("ipm inject sPackageManager set FAIL " + t);
        }
        try {
            replaceSystemService("package");
        } catch (Throwable t) {
            diagLog("ipm inject replaceSystemService FAIL " + t);
        }
        try {
            Object systemContext = BRActivityThread.get(BlackBoxCore.mainThread()).getSystemContext();
            BRContextImpl.get(systemContext).getPackageManager();
            PackageManager packageManager = BRContextImpl.get(systemContext).mPackageManager();
            if (packageManager != null) {
                try {
                    BRPackageManager.get().disableApplicationInfoCache();
                } catch (Throwable t) {
                    diagLog("ipm inject disableApplicationInfoCache FAIL " + t);
                }
                try {
                    Reflector.on("android.app.ApplicationPackageManager")
                            .field("mPM")
                            .set(packageManager, proxyInvocation);
                } catch (Throwable t) {
                    diagLog("ipm inject mPM set FAIL " + t);
                }
            }
        } catch (Throwable t) {
            diagLog("ipm inject systemContext FAIL " + t);
        }
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @Override
    protected void onBindMethod() {
        super.onBindMethod();
        addMethodHook(new ValueMethodProxy("addOnPermissionsChangeListener", 0));
        addMethodHook(new ValueMethodProxy("removeOnPermissionsChangeListener", 0));
        addMethodHook(new SimpleAudioPermissionHook());
        addMethodHook(new CheckUidPermission());
        addMethodHook(new CheckSelfPermission());
        addMethodHook(new ShouldShowRequestPermissionRationale());
        addMethodHook(new RequestPermissions());
        addMethodHook(new DisableIconLoading());
        addMethodHook(new SetSplashScreenTheme());
        addMethodHook(new XiaomiSecurityBypass());
    }

    // ===== DevxyzClone 1.1.2 (F2): query-call containment at the PM
    // stub dispatch =====
    // Mirrors the safe-default pattern IActivityManagerProxy.invoke()
    // already applies to the AM stub: an exception escaping a QUERY-TYPE
    // PackageManager call must not propagate into the guest, where an
    // unarmored caller (framework code running inside UI composition is
    // the case that killed the Muse clone) dies on the spot. Query
    // calls are pure reads with well-defined "absent" answers, so
    // returning the method's safe default is semantically safe.
    // Mutating / install-type calls are deliberately NOT covered: their
    // exceptions propagate exactly as in 1.1.1.
    private static boolean isContainedQueryMethod(String name) {
        return "getPackageInfo".equals(name)
                || "getPackageInfoVersioned".equals(name)
                || "getApplicationInfo".equals(name)
                || "getProviderInfo".equals(name)
                || "getComponentEnabledSetting".equals(name)
                || "getApplicationEnabledSetting".equals(name)
                || "resolveIntent".equals(name)
                || "resolveService".equals(name)
                || "resolveContentProvider".equals(name)
                || "queryIntentActivities".equals(name)
                || "queryIntentServices".equals(name)
                || "queryIntentReceivers".equals(name)
                || "queryContentProviders".equals(name)
                || "checkSignatures".equals(name);
    }

    private static Object querySafeDefault(String name) {
        if ("getComponentEnabledSetting".equals(name)
                || "getApplicationEnabledSetting".equals(name)) {
            return PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
        }
        if ("checkSignatures".equals(name)) {
            return PackageManager.SIGNATURE_NO_MATCH;
        }
        return null;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        try {
            return super.invoke(proxy, method, args);
        } catch (Throwable e) {
            String name = method.getName();
            if (!isContainedQueryMethod(name)) {
                throw e;
            }
            diagLog("pmQueryContained method=" + name
                    + " caller=" + BActivityThread.getAppPackageName()
                    + " err=" + e.getClass().getSimpleName()
                    + " -> safe default (1.1.2)");
            return querySafeDefault(name);
        }
    }

    @ProxyMethod("resolveIntent")
    public static class ResolveIntent extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Intent intent = (Intent) args[0];

            // DevxyzClone fix (round 2, ported): intents aimed at the real
            // Facebook app must not resolve for clones.
            if (shouldHideFacebookApp(intent)) {
                diagLog("resolveIntent caller=" + BlackBoxCore.getAppPackageName()
                        + " " + diagIntentSummary(intent) + " -> null (katana hidden)");
                return null;
            }

            // base49: privacy-first Samsung Health behavior - when host
            // Samsung Account fallback is OFF, SaSDK cannot resolve
            // intents into the host Samsung Account app.
            if (shouldHideHostSamsungAccountForSamsungHealth(intent)) {
                diagLog("resolveIntent caller=" + BlackBoxCore.getAppPackageName()
                        + " " + diagIntentSummary(intent) + " -> null (samsung account hidden)");
                return null;
            }

            // DevxyzClone 1.0.10 (ported): FB redirect-URI probes are
            // answered truthfully by the virtual registry below (hiding
            // them made the SDK conclude no login handler exists); this
            // line records the probe so the log shows what followed.
            if (isFacebookRedirectQuery(intent)) {
                diagLog("resolveIntent caller=" + BlackBoxCore.getAppPackageName()
                        + " " + diagIntentSummary(intent)
                        + " (FB redirect probe: passing through to virtual registry)");
            }

            String resolvedType = (String) args[1];
            int flags = MethodParameterUtils.toInt(args[2]);
            ResolveInfo resolveInfo = BlackBoxCore.getBPackageManager().resolveIntent(intent, resolvedType, flags, BlackBoxCore.getUserId());
            if (resolveInfo != null) {
                if (diagIsFacebookIntent(intent)) {
                    diagLog("resolveIntent caller=" + BlackBoxCore.getAppPackageName()
                            + " " + diagIntentSummary(intent) + " -> virtual "
                            + (resolveInfo.activityInfo != null ? resolveInfo.activityInfo.packageName : null));
                }
                return resolveInfo;
            }
            MethodParameterUtils.replaceUserIdIfNeeded(args, args.length - 1);
            Object hostOut = method.invoke(who, args);
            // Implicit intents can still land on Katana through the host
            // result; suppress that too so the SDK takes the web flow.
            if (hostOut instanceof ResolveInfo && isFacebookAppHiddenFromCurrentApp()) {
                ResolveInfo hostRi = (ResolveInfo) hostOut;
                if (hostRi.activityInfo != null
                        && PKG_FACEBOOK_KATANA.equals(hostRi.activityInfo.packageName)) {
                    diagLog("resolveIntent caller=" + BlackBoxCore.getAppPackageName()
                            + " " + diagIntentSummary(intent) + " -> null (katana host result suppressed)");
                    return null;
                }
            }
            // Merge adaptation: implicit intents can also land on the host
            // Samsung Account through the host result; suppress that too
            // for Samsung Health callers (base49 only gated the explicit
            // target above). Ours wins over base49's unfiltered host
            // fallthrough here, exactly as for Katana.
            if (hostOut instanceof ResolveInfo
                    && shouldHideHostSamsungAccountForSamsungHealthCaller()) {
                ResolveInfo hostRi = (ResolveInfo) hostOut;
                if (hostRi.activityInfo != null
                        && PKG_SAMSUNG_ACCOUNT.equals(hostRi.activityInfo.packageName)) {
                    diagLog("resolveIntent caller=" + BlackBoxCore.getAppPackageName()
                            + " " + diagIntentSummary(intent) + " -> null (samsung account host result suppressed)");
                    return null;
                }
            }
            if (diagIsFacebookIntent(intent)) {
                diagLog("resolveIntent caller=" + BlackBoxCore.getAppPackageName()
                        + " " + diagIntentSummary(intent) + " -> "
                        + (hostOut instanceof ResolveInfo && ((ResolveInfo) hostOut).activityInfo != null
                            ? ((ResolveInfo) hostOut).activityInfo.packageName : String.valueOf(hostOut)));
            }
            return hostOut;
        }
    }

    @ProxyMethod("resolveService")
    public static class ResolveService extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Intent intent = (Intent) args[0];
            String resolvedType = (String) args[1];
            int flags = MethodParameterUtils.toInt(args[2]);
            // Round 4 (ported): Katana services stay hidden, and Custom
            // Tabs must look unsupported inside clones (its OAuth redirect
            // cannot return here).
            // DevxyzClone 1.1.1: the two kills are decoupled - the Katana
            // service kill follows the visibility gate (lifts when the
            // native route is active), the Custom Tabs kill follows the
            // OAuth route being in play for this caller.
            if (shouldHideFacebookService(intent)) {
                diagLog("resolveService caller=" + BlackBoxCore.getAppPackageName()
                        + " " + diagIntentSummary(intent) + " -> null (katana hidden)");
                return null;
            }
            if (isCustomTabsServiceIntent(intent) && isCustomTabsDisabledInClone()) {
                diagLog("resolveService caller=" + BlackBoxCore.getAppPackageName()
                        + " " + diagIntentSummary(intent) + " -> null (customTabsKill)");
                return null;
            }
            // Merge adaptation: base49 Samsung gate applied to services.
            if (shouldHideHostSamsungAccountForSamsungHealth(intent)) {
                diagLog("resolveService caller=" + BlackBoxCore.getAppPackageName()
                        + " " + diagIntentSummary(intent) + " -> null (samsung account hidden)");
                return null;
            }
            ResolveInfo resolveInfo = BlackBoxCore.getBPackageManager().resolveService(intent, flags, resolvedType, BlackBoxCore.getUserId());
            if (resolveInfo != null) {
                return resolveInfo;
            }
            MethodParameterUtils.replaceUserIdIfNeeded(args, args.length - 1);
            Object hostOut = method.invoke(who, args);
            if (hostOut instanceof ResolveInfo && isFacebookAppHiddenFromCurrentApp()) {
                ResolveInfo hostRi = (ResolveInfo) hostOut;
                if (hostRi.serviceInfo != null
                        && PKG_FACEBOOK_KATANA.equals(hostRi.serviceInfo.packageName)) {
                    diagLog("resolveService caller=" + BlackBoxCore.getAppPackageName()
                            + " " + diagIntentSummary(intent) + " -> null (katana host result suppressed)");
                    return null;
                }
            }
            if (hostOut instanceof ResolveInfo
                    && shouldHideHostSamsungAccountForSamsungHealthCaller()) {
                ResolveInfo hostRi = (ResolveInfo) hostOut;
                if (hostRi.serviceInfo != null
                        && PKG_SAMSUNG_ACCOUNT.equals(hostRi.serviceInfo.packageName)) {
                    diagLog("resolveService caller=" + BlackBoxCore.getAppPackageName()
                            + " " + diagIntentSummary(intent) + " -> null (samsung account host result suppressed)");
                    return null;
                }
            }
            return hostOut;
        }
    }

    // Ported: this hook does not exist in stock NewBlackbox, so without it
    // a clone's queryIntentActivities was answered by the REAL
    // PackageManager (Katana and SetupWizard fully visible to SDK probes).
    @ProxyMethod("queryIntentActivities")
    public static class QueryIntentActivities extends MethodHook {
        @Override
        @SuppressWarnings("unchecked")
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Intent intent = MethodParameterUtils.getFirstParam(args, Intent.class);
            String type = MethodParameterUtils.getFirstParam(args, String.class);
            Integer flags = MethodParameterUtils.getFirstParam(args, Integer.class);

            // DevxyzClone 1.0.10 (ported): FB redirect probes pass through
            // to the virtual registry (see ResolveIntent); log only.
            if (isFacebookRedirectQuery(intent)) {
                diagLog("queryIntentActivities caller=" + BlackBoxCore.getAppPackageName()
                        + " " + diagIntentSummary(intent)
                        + " (FB redirect probe: passing through to virtual registry)");
            }

            List<ResolveInfo> resolves = BlackBoxCore.getBPackageManager()
                    .queryIntentActivities(intent, flags, type, BActivityThread.getUserId());

            if (resolves != null && !resolves.isEmpty()) {
                // DevxyzClone fix (round 2, ported): strip the real
                // Facebook app from results.
                if (isFacebookAppHiddenFromCurrentApp()) {
                    resolves = filterOutFacebookActivities(resolves);
                }
                // base49: strip host Samsung Account for Samsung Health.
                if (shouldHideHostSamsungAccountForSamsungHealthCaller()) {
                    resolves = filterOutSamsungAccountActivities(resolves);
                }
                if (diagIsFacebookIntent(intent)) {
                    StringBuilder pkgs = new StringBuilder();
                    for (ResolveInfo ri : resolves) {
                        if (ri != null && ri.activityInfo != null) {
                            pkgs.append(ri.activityInfo.packageName).append(',');
                        }
                    }
                    diagLog("queryIntentActivities caller=" + BlackBoxCore.getAppPackageName()
                            + " " + diagIntentSummary(intent) + " -> virtual [" + pkgs + "]");
                }
                if (BuildCompat.isN()) {
                    return ParceledListSliceCompat.create(resolves);
                }
                return resolves;
            }

            MethodParameterUtils.replaceUserIdIfNeeded(args, args.length - 1);
            Object hostOut = method.invoke(who, args);

            // Ours wins over base49 here: base49 returned this host list
            // unfiltered except for Samsung Account, which exposes the
            // real Katana to implicit-intent probes. Both filters apply.
            if (!isFacebookAppHiddenFromCurrentApp()
                    && !shouldHideHostSamsungAccountForSamsungHealthCaller()) {
                return hostOut;
            }

            List<ResolveInfo> hostList = null;
            if (hostOut instanceof List) {
                hostList = (List<ResolveInfo>) hostOut;
            } else if (ParceledListSliceCompat.isParceledListSlice(hostOut)) {
                try {
                    hostList = Reflector.with(hostOut).method("getList").call();
                } catch (Throwable ignored) {
                }
            }

            if (isFacebookAppHiddenFromCurrentApp()) {
                hostList = filterOutFacebookActivities(hostList);
            }
            if (shouldHideHostSamsungAccountForSamsungHealthCaller()) {
                hostList = filterOutSamsungAccountActivities(hostList);
            }
            if (diagIsFacebookIntent(intent)) {
                StringBuilder pkgs = new StringBuilder();
                if (hostList != null) {
                    for (ResolveInfo ri : hostList) {
                        if (ri != null && ri.activityInfo != null) {
                            pkgs.append(ri.activityInfo.packageName).append(',');
                        }
                    }
                }
                diagLog("queryIntentActivities caller=" + BlackBoxCore.getAppPackageName()
                        + " " + diagIntentSummary(intent) + " -> host [" + pkgs + "]");
            }
            if (hostList == null) {
                return hostOut;
            }
            if (BuildCompat.isN()) {
                return ParceledListSliceCompat.create(hostList);
            }
            return hostList;
        }
    }

    // Ported: also absent from stock NewBlackbox.
    @ProxyMethod("queryIntentServices")
    public static class QueryIntentServices extends MethodHook {
        @Override
        @SuppressWarnings("unchecked")
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Intent intent = MethodParameterUtils.getFirstParam(args, Intent.class);
            // DevxyzClone 1.1.1: decoupled like ResolveService - Katana
            // service queries follow the visibility gate, Custom Tabs
            // service queries follow the OAuth-route predicate.
            if (intent != null && isFacebookAppHiddenFromCurrentApp()
                    && shouldHideFacebookService(intent)) {
                diagLog("queryIntentServices caller=" + BlackBoxCore.getAppPackageName()
                        + " " + diagIntentSummary(intent) + " -> [] (hidden in clones)");
                if (BuildCompat.isN()) {
                    return ParceledListSliceCompat.create(new ArrayList<ResolveInfo>());
                }
                return new ArrayList<ResolveInfo>();
            }
            // Merge adaptation: base49 Samsung gate applied to services.
            if (intent != null && shouldHideHostSamsungAccountForSamsungHealth(intent)) {
                diagLog("queryIntentServices caller=" + BlackBoxCore.getAppPackageName()
                        + " " + diagIntentSummary(intent) + " -> [] (samsung account hidden)");
                if (BuildCompat.isN()) {
                    return ParceledListSliceCompat.create(new ArrayList<ResolveInfo>());
                }
                return new ArrayList<ResolveInfo>();
            }
            if (intent != null && isCustomTabsServiceIntent(intent)
                    && isCustomTabsDisabledInClone()) {
                diagLog("queryIntentServices caller=" + BlackBoxCore.getAppPackageName()
                        + " " + diagIntentSummary(intent) + " -> [] (customTabsKill)");
                if (BuildCompat.isN()) {
                    return ParceledListSliceCompat.create(new ArrayList<ResolveInfo>());
                }
                return new ArrayList<ResolveInfo>();
            }
            // 1.3.4 virtual-first: this hook used to answer from the
            // HOST PackageManager only (filtered), so a cloned GMS
            // service (authenticator / sign-in) was invisible to
            // queryIntentServices probes while the host copy leaked
            // through. Query the virtual registry first, then merge in
            // host results for OPEN packages only (plus WebView
            // providers), keeping the Katana / Samsung / CustomTabs
            // filters on both halves.
            Integer flagsBox = MethodParameterUtils.getFirstParam(args, Integer.class);
            int flags = flagsBox != null ? flagsBox : 0;
            if (flagsBox == null && args != null) {
                // Newer AIDL shapes carry flags as long.
                for (Object arg : args) {
                    if (arg instanceof Number) {
                        flags = ((Number) arg).intValue();
                        break;
                    }
                }
            }
            List<ResolveInfo> merged = new ArrayList<>();
            java.util.Set<String> seenComponents = new java.util.HashSet<>();
            int virtualCount = 0;
            try {
                Object bpms = BlackBoxCore.getBPackageManager().getServiceWithFallback();
                if (bpms != null) {
                    List<ResolveInfo> virtual = ((top.niunaijun.blackbox.core.system.pm.IBPackageManagerService) bpms)
                            .queryIntentServices(intent, flags, BActivityThread.getUserId());
                    if (virtual != null) {
                        if (isFacebookAppHiddenFromCurrentApp()) {
                            virtual = filterOutFacebookServices(virtual);
                        }
                        if (shouldHideHostSamsungAccountForSamsungHealthCaller()) {
                            virtual = filterOutSamsungAccountServices(virtual);
                        }
                        for (ResolveInfo ri : virtual) {
                            if (ri == null || ri.serviceInfo == null) {
                                continue;
                            }
                            String key = ri.serviceInfo.packageName + "/" + ri.serviceInfo.name;
                            if (seenComponents.add(key)) {
                                merged.add(ri);
                                virtualCount++;
                            }
                        }
                    }
                }
            } catch (Throwable t) {
                diagLog("queryIntentServices virtual query FAIL caller="
                        + BlackBoxCore.getAppPackageName()
                        + " " + diagIntentSummary(intent) + " err=" + t);
            }

            int hostOpenCount = 0;
            try {
                MethodParameterUtils.replaceUserIdIfNeeded(args, args.length - 1);
                Object hostOut = method.invoke(who, args);
                List<ResolveInfo> hostList = null;
                if (hostOut instanceof List) {
                    hostList = (List<ResolveInfo>) hostOut;
                } else if (ParceledListSliceCompat.isParceledListSlice(hostOut)) {
                    try {
                        hostList = Reflector.with(hostOut).method("getList").call();
                    } catch (Throwable ignored) {
                    }
                }
                if (hostList != null) {
                    if (isFacebookAppHiddenFromCurrentApp()) {
                        hostList = filterOutFacebookServices(hostList);
                    }
                    if (shouldHideHostSamsungAccountForSamsungHealthCaller()) {
                        hostList = filterOutSamsungAccountServices(hostList);
                    }
                    for (ResolveInfo ri : hostList) {
                        if (ri == null || ri.serviceInfo == null) {
                            continue;
                        }
                        String hostPkg = ri.serviceInfo.packageName;
                        // Host half: open packages (and WebView
                        // providers) only - everything else must come
                        // from the virtual registry or not at all.
                        if (!AppSystemEnv.isOpenPackage(hostPkg)
                                && !isWebViewProviderPackage(hostPkg)) {
                            continue;
                        }
                        String key = hostPkg + "/" + ri.serviceInfo.name;
                        if (seenComponents.add(key)) {
                            merged.add(ri);
                            hostOpenCount++;
                        }
                    }
                }
            } catch (Throwable t) {
                // Host half failed; the virtual answer still stands.
                diagLog("queryIntentServices host query FAIL caller="
                        + BlackBoxCore.getAppPackageName()
                        + " " + diagIntentSummary(intent) + " err=" + t
                        + " result=virtual-only");
            }
            diagLog("queryIntentServices caller=" + BlackBoxCore.getAppPackageName()
                    + " " + diagIntentSummary(intent)
                    + " -> virtual=" + virtualCount + " hostOpen=" + hostOpenCount
                    + " total=" + merged.size());
            if (BuildCompat.isN()) {
                return ParceledListSliceCompat.create(merged);
            }
            return merged;
        }
    }

    // base49: enabled-setting persistence through the virtual registry
    // (ours121 stubbed setComponentEnabledSetting as a no-op and had no
    // application-level hooks at all, so alias/component toggling inside
    // a clone silently did nothing). Grafted with two ours-side guards:
    // a caller for whom Katana / host Samsung Account is hidden cannot
    // mutate that package's components, and an unknown package is a
    // no-op/default instead of base49's throw (DevxyzClone 1.1.2: a
    // routine PM miss must never throw into a guest).
    @ProxyMethod("setComponentEnabledSetting")
    public static class SetComponentEnabledSetting extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ComponentName componentName = args != null && args.length > 0
                    ? (ComponentName) args[0] : null;
            if (componentName == null) {
                return null;
            }
            String packageName = componentName.getPackageName();
            if (shouldHideFacebookApp(packageName)
                    || shouldHideHostSamsungAccountForSamsungHealth(packageName)) {
                diagLog("setComponentEnabledSetting caller=" + BlackBoxCore.getAppPackageName()
                        + " cmp=" + componentName.flattenToShortString() + " -> no-op (hidden)");
                return null;
            }
            if (packageName != null && BlackBoxCore.get().isInstalled(packageName, BlackBoxCore.getUserId())) {
                BlackBoxCore.getBPackageManager().setComponentEnabledSetting(
                        componentName, (Integer) args[1], (Integer) args[2], BlackBoxCore.getUserId());
                return null;
            }
            if (packageName != null && AppSystemEnv.isOpenPackage(packageName)) {
                MethodParameterUtils.replaceUserIdIfNeeded(args, 3);
                return method.invoke(who, args);
            }
            diagLog("setComponentEnabledSetting caller=" + BlackBoxCore.getAppPackageName()
                    + " cmp=" + componentName.flattenToShortString() + " -> no-op (unknown package)");
            return null;
        }
    }

    @ProxyMethod("setApplicationEnabledSetting")
    public static class SetApplicationEnabledSetting extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String packageName = args != null && args.length > 0 ? (String) args[0] : null;
            if (packageName == null) {
                return null;
            }
            if (shouldHideFacebookApp(packageName)
                    || shouldHideHostSamsungAccountForSamsungHealth(packageName)) {
                diagLog("setApplicationEnabledSetting caller=" + BlackBoxCore.getAppPackageName()
                        + " q=" + packageName + " -> no-op (hidden)");
                return null;
            }
            if (BlackBoxCore.get().isInstalled(packageName, BlackBoxCore.getUserId())) {
                BlackBoxCore.getBPackageManager().setApplicationEnabledSetting(
                        packageName, (Integer) args[1], (Integer) args[2], BlackBoxCore.getUserId());
                return null;
            }
            if (AppSystemEnv.isOpenPackage(packageName)) {
                MethodParameterUtils.replaceUserIdIfNeeded(args, 3);
                return method.invoke(who, args);
            }
            diagLog("setApplicationEnabledSetting caller=" + BlackBoxCore.getAppPackageName()
                    + " q=" + packageName + " -> no-op (unknown package)");
            return null;
        }
    }

    @ProxyMethod("getApplicationEnabledSetting")
    public static class GetApplicationEnabledSetting extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String packageName = args != null && args.length > 0 ? (String) args[0] : null;
            if (packageName == null
                    || shouldHideFacebookApp(packageName)
                    || shouldHideHostSamsungAccountForSamsungHealth(packageName)) {
                return PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
            }
            if (BlackBoxCore.get().isInstalled(packageName, BlackBoxCore.getUserId())) {
                return BlackBoxCore.getBPackageManager()
                        .getApplicationEnabledSetting(packageName, BlackBoxCore.getUserId());
            }
            if (AppSystemEnv.isOpenPackage(packageName)) {
                MethodParameterUtils.replaceUserIdIfNeeded(args, args.length - 1);
                return method.invoke(who, args);
            }
            // base49 threw NameNotFoundException here; ours 1.1.2 no-throw
            // principle wins (also covered by query containment above).
            diagLog("getApplicationEnabledSetting caller=" + BlackBoxCore.getAppPackageName()
                    + " q=" + packageName + " -> COMPONENT_ENABLED_STATE_DEFAULT (unknown package)");
            return PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
        }
    }

    // base49: getInstallSourceInfo privacy fake. Without this hook the
    // call reaches the real PM under the guest's own package name (or
    // leaks the host installer/store identity). Virtual packages, the
    // fake vending package and the host-as-self identity all answer with
    // a null-field InstallSourceInfo; open packages pass through; hidden
    // Katana / host Samsung Account answer NameNotFoundException, which
    // is this API's documented "not installed" signal (so this hook is
    // deliberately NOT in the query-containment list: returning null
    // would break its @NonNull contract).
    @ProxyMethod("getInstallSourceInfo")
    public static class GetInstallSourceInfo extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String packageName = args != null && args.length > 0 ? (String) args[0] : null;
            if (packageName == null) {
                return method.invoke(who, args);
            }
            if (shouldHideFacebookApp(packageName)
                    || shouldHideHostSamsungAccountForSamsungHealth(packageName)) {
                diagLog("getInstallSourceInfo caller=" + BlackBoxCore.getAppPackageName()
                        + " q=" + packageName + " -> NameNotFound (hidden)");
                throw new PackageManager.NameNotFoundException(packageName);
            }

            int userId = BlackBoxCore.getUserId();
            if (BlackBoxCore.get().isInstalled(packageName, userId)
                    || "com.android.vending".equals(packageName)
                    || packageName.equals(BlackBoxCore.getHostPkg())) {
                Object info = createFakeInstallSourceInfo();
                if (info != null) {
                    return info;
                }
                // Last resort: behave like "not installed" rather than crashing the caller with NPE.
                throw new PackageManager.NameNotFoundException(packageName);
            }

            if (AppSystemEnv.isOpenPackage(packageName)) {
                MethodParameterUtils.replaceUserIdIfNeeded(args, args.length - 1);
                return method.invoke(who, args);
            }

            throw new PackageManager.NameNotFoundException(packageName);
        }

        private Object createFakeInstallSourceInfo() {
            // Privacy-first: never leak host installer / store identity. Return an object with null fields.
            try {
                Class<?> cls = Class.forName("android.content.pm.InstallSourceInfo");
                Constructor<?>[] ctors = cls.getDeclaredConstructors();
                if (ctors == null || ctors.length == 0) {
                    return null;
                }
                for (Constructor<?> ctor : ctors) {
                    try {
                        ctor.setAccessible(true);
                        Class<?>[] types = ctor.getParameterTypes();
                        Object[] params = new Object[types.length];
                        for (int i = 0; i < types.length; i++) {
                            Class<?> t = types[i];
                            if (t == String.class) {
                                params[i] = null;
                            } else if (t == int.class || t == Integer.class) {
                                params[i] = 0;
                            } else if (t == boolean.class || t == Boolean.class) {
                                params[i] = false;
                            } else {
                                // SigningInfo / other parcelables: null
                                params[i] = null;
                            }
                        }
                        return ctor.newInstance(params);
                    } catch (Throwable ignored) {
                    }
                }
            } catch (Throwable ignored) {
            }
            return null;
        }
    }

    @ProxyMethod("getPackageInfo")
    public static class GetPackageInfo extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String packageName = (String) args[0];
            int flags = MethodParameterUtils.toInt(args[1]);

            // DevxyzClone fix (round 2, ported): the real Facebook app is
            // invisible to clones.
            if (shouldHideFacebookApp(packageName)) {
                return null;
            }

            // base49: Samsung Health SaSDK should not detect the host
            // Samsung Account package unless the explicit per-app
            // fallback toggle is enabled.
            if (shouldHideHostSamsungAccountForSamsungHealth(packageName)) {
                return null;
            }

            if ("com.android.vending".equals(packageName)) {
                // 1.3.4: virtual-installed Vending answers with its real
                // virtual PackageInfo; the base49 fake is only the
                // fallback when Vending is not cloned for this user.
                return vendingPackageInfo(who, method, args, flags, "getPackageInfo");
            }
            
            PackageInfo packageInfo = BlackBoxCore.getBPackageManager().getPackageInfo(packageName, flags, BlackBoxCore.getUserId());
            if (packageInfo != null) {
                
                // DevxyzClone 1.1.1 (STUDY-KATANA-NATIVE condition B;
                // ported back from the frozen fork's round 1, where this
                // exact block shipped in GetPackageInfo): a virtual app
                // that asks for the HOST package's info is almost always
                // asking about ITSELF through the proxy identity (its
                // framework package name is the host's). SDKs such as
                // Facebook Login compute the app's key hash from these
                // signatures; returning the host's real signatures makes
                // the SDK present the host's identity and the login is
                // rejected ("Invalid key hash"). Substitute the current
                // virtual app's own signatures so the app presents its
                // genuine signing identity, exactly as on a real device.
                if (packageName != null && packageName.equals(BlackBoxCore.getHostPkg())
                        && shouldAttachSigningInfo(flags)) {
                    replaceSignaturesWithCurrentApp(packageInfo, flags);
                }

                if (packageInfo.requestedPermissions != null && packageInfo.requestedPermissionsFlags != null) {
                    for (int i = 0; i < packageInfo.requestedPermissions.length; i++) {
                        String perm = packageInfo.requestedPermissions[i];
                        if (perm != null && (perm.equals(android.Manifest.permission.RECORD_AUDIO)
                                || perm.equals("android.permission.FOREGROUND_SERVICE_MICROPHONE")
                                || perm.equals(android.Manifest.permission.MODIFY_AUDIO_SETTINGS)
                                || perm.equals(android.Manifest.permission.CAPTURE_AUDIO_OUTPUT))) {
                            packageInfo.requestedPermissionsFlags[i] |= PackageInfo.REQUESTED_PERMISSION_GRANTED;
                        }
                    }
                }
                // DevxyzClone 1.1.5 (STUDY-KATANA-SIDE §5, observation
                // hook 3): the signature answer actually returned for the
                // two packages caller validation depends on, hashed the
                // way Facebook computes an app key hash. Genuine ML =
                // 1lnFOXqPKltvNInlRqOJylT9KPw= ; the re-signed lab APK =
                // 3yzO9SY58ZfUVehKbaQvtxQbMj8= ; Katana's own hash under
                // q=<hostPkg> from a katana caller = the §2 trap caught
                // in the act.
                if (shouldAttachSigningInfo(flags) && packageName != null
                        && ("com.mobile.legends".equals(packageName)
                        || packageName.equals(BlackBoxCore.getHostPkg()))) {
                    diagLog("sigAnswer caller=" + BlackBoxCore.getAppPackageName()
                            + " q=" + packageName
                            + " hash=" + diagKeyHash(packageInfo.signatures));
                }
                diagProbeAnswer(packageName, true, "getPackageInfo-virtual");
                return packageInfo;
            }
            if (AppSystemEnv.isOpenPackage(packageName)
                    || isWebViewProviderPackage(packageName)) {
                MethodParameterUtils.replaceUserIdIfNeeded(args, args.length - 1);
                Object result = method.invoke(who, args);
                diagProbeAnswer(packageName, result != null, "getPackageInfo-passthrough");
                // DevxyzClone 1.1.1 (condition B): same self-identity fix
                // for the passthrough path - never let the host's real
                // signatures reach a virtual app asking about itself.
                if (result instanceof PackageInfo && packageName != null
                        && packageName.equals(BlackBoxCore.getHostPkg())
                        && shouldAttachSigningInfo(flags)) {
                    replaceSignaturesWithCurrentApp((PackageInfo) result, flags);
                }
                return result;
            }
            return null;
        }
        

        // DevxyzClone fix (round 1 in the frozen fork, ported back in
        // 1.1.1 per STUDY-KATANA-NATIVE condition B): replace a
        // PackageInfo's signatures with the current virtual app's own
        // signatures (see the call sites in hook() above). No-op in the
        // host process itself, where the "current app" IS the host.
        private void replaceSignaturesWithCurrentApp(PackageInfo target, int flags) {
            if (target == null) {
                return;
            }
            try {
                String hostPkg = BlackBoxCore.getHostPkg();
                String currentPkg = BlackBoxCore.getAppPackageName();
                if (hostPkg == null || currentPkg == null || hostPkg.equals(currentPkg)) {
                    return;
                }
                // DevxyzClone 1.1.5 (STUDY-KATANA-SIDE §2, belt-and-
                // braces for §5 #1): this helper is only ever invoked for
                // HOST-package answers. A Meta-family querier asking
                // about the host is not asking about itself - it is
                // validating a CALLER whose identity collapsed to the
                // host (ActivityStack's getCallingPackage fallback).
                // Substituting the querier's own certs would hand Katana
                // its own key hash as the "caller's", which Facebook's
                // server rejects at the token mint. Never substitute for
                // a Meta-family querier (katana/orca/wakizashi/aura).
                if (isMetaFamilyCaller(currentPkg)
                        || PKG_FACEBOOK_KATANA.equals(currentPkg)) {
                    diagLog("sigSubst SKIPPED meta-querier caller=" + currentPkg
                            + " q=" + hostPkg);
                    return;
                }
                PackageInfo own = BlackBoxCore.getBPackageManager()
                        .getPackageInfo(currentPkg, flags, BlackBoxCore.getUserId());
                if (own == null) {
                    return;
                }
                attachSigningInfo(target, own);
                // DevxyzClone 1.1.1 diagnostics: record that a host-
                // package answer left with the caller's own identity.
                diagLog("getPackageInfo sigSubst applied caller=" + currentPkg
                        + " q=" + hostPkg
                        + " sigHash=" + diagKeyHash(target.signatures)
                        + " signingInfoHash=" + diagSigningInfoHash(target.signingInfo));
            } catch (Throwable ignored) {
            }
        }

    }


    // ===== base49 vending fake + host_signing_fallback (shared by
    // getPackageInfo and getPackageInfoVersioned) =====
    private static boolean shouldAttachSigningInfo(int flags) {
        // GET_SIGNATURES is deprecated but still used by some libs.
        final int GET_SIGNATURES = 0x00000040;
        // GET_SIGNING_CERTIFICATES replaces GET_SIGNATURES on P+.
        final int GET_SIGNING_CERTIFICATES = 0x08000000;
        return (flags & (GET_SIGNATURES | GET_SIGNING_CERTIFICATES)) != 0;
    }

    private static boolean isHostSigningFallbackEnabled() {
        try {
            Context context = BlackBoxCore.getContext();
            if (context == null) {
                return false;
            }
            String prefsName = context.getPackageName() + "_preferences";
            return context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
                    .getBoolean("host_signing_fallback", false);
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static PackageInfo tryGetRealHostPackageInfo(Object who, Method method, Object[] args) {
        try {
            Object[] argsCopy = args != null ? args.clone() : null;
            if (argsCopy == null) {
                return null;
            }
            MethodParameterUtils.replaceUserIdIfNeeded(argsCopy, argsCopy.length - 1);
            Object out = method.invoke(who, argsCopy);
            return (out instanceof PackageInfo) ? (PackageInfo) out : null;
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static void attachSigningInfo(PackageInfo target, PackageInfo source) {
        if (target == null || source == null) {
            return;
        }
        try {
            if (source.signingInfo != null) {
                target.signingInfo = source.signingInfo;
            }
        } catch (Throwable ignored) {
        }
        try {
            if (source.signatures != null && source.signatures.length > 0) {
                target.signatures = source.signatures;
            }
        } catch (Throwable ignored) {
        }
    }

    private static PackageInfo createFakeGooglePlayServicesPackageInfo() {
        PackageInfo packageInfo = new PackageInfo();
        packageInfo.packageName = "com.android.vending";
        packageInfo.versionName = "33.8.16-21";
        packageInfo.versionCode = 83381621;

        ApplicationInfo appInfo = new ApplicationInfo();
        appInfo.packageName = "com.android.vending";
        appInfo.name = "Google Play Store";
        appInfo.flags = ApplicationInfo.FLAG_SYSTEM;
        appInfo.uid = 10001;
        packageInfo.applicationInfo = appInfo;

        Slog.d(TAG, "GetPackageInfo: Providing fake Google Play Services info");
        return packageInfo;
    }

    // base49 vending answer for either getPackageInfo entry point:
    // fully fake unless host_signing_fallback is explicitly opted in.
    // 1.3.4: Vending lane shared by getPackageInfo /
    // getPackageInfoVersioned - virtual answer when cloned, fake only
    // as fallback, decision logged either way.
    private static PackageInfo vendingPackageInfo(Object who, Method method, Object[] args,
                                                  int flags, String via) {
        try {
            if (BlackBoxCore.getBPackageManager()
                    .isInstalled("com.android.vending", BlackBoxCore.getUserId())) {
                PackageInfo virtual = BlackBoxCore.getBPackageManager()
                        .getPackageInfo("com.android.vending", flags, BlackBoxCore.getUserId());
                if (virtual != null) {
                    diagLog(via + " vending caller=" + BlackBoxCore.getAppPackageName()
                            + " lane=virtual version=" + virtual.versionName);
                    return virtual;
                }
                diagLog(via + " vending caller=" + BlackBoxCore.getAppPackageName()
                        + " virtualInstalled=true but BPMS answer null lane=fake-fallback");
            } else {
                diagLog(via + " vending caller=" + BlackBoxCore.getAppPackageName()
                        + " virtualInstalled=false lane=fake-fallback");
            }
        } catch (Throwable t) {
            diagLog(via + " vending caller=" + BlackBoxCore.getAppPackageName()
                    + " virtual check FAIL err=" + t + " lane=fake-fallback");
        }
        return fakeVendingPackageInfo(who, method, args, flags);
    }

    private static PackageInfo fakeVendingPackageInfo(Object who, Method method, Object[] args, int flags) {
        PackageInfo fake = createFakeGooglePlayServicesPackageInfo();
        if (shouldAttachSigningInfo(flags) && isHostSigningFallbackEnabled()) {
            PackageInfo real = tryGetRealHostPackageInfo(who, method, args);
            if (real != null) {
                attachSigningInfo(fake, real);
            }
        }
        return fake;
    }

    // Ported: absent from stock NewBlackbox - this AIDL entry point
    // otherwise bypasses the Katana hiding entirely with real signatures.
    // (The old base's host-signature substitution block was deliberately
    // NOT ported in 1.1.0; DevxyzClone 1.1.1 ports it back per
    // STUDY-KATANA-NATIVE condition B - see the inline block below and
    // GetPackageInfo's replaceSignaturesWithCurrentApp.)
    @ProxyMethod("getPackageInfoVersioned")
    public static class GetPackageInfoVersioned extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            android.content.pm.VersionedPackage vp =
                    (android.content.pm.VersionedPackage) args[0];
            String packageName = vp != null ? vp.getPackageName() : null;
            int flags = MethodParameterUtils.toInt(args[1]);
            if (packageName == null) {
                return method.invoke(who, args);
            }
            if (shouldHideFacebookApp(packageName)) {
                diagLog("getPackageInfoVersioned caller=" + BlackBoxCore.getAppPackageName()
                        + " q=" + packageName + " -> null (katana hidden)");
                return null;
            }
            if (shouldHideHostSamsungAccountForSamsungHealth(packageName)) {
                diagLog("getPackageInfoVersioned caller=" + BlackBoxCore.getAppPackageName()
                        + " q=" + packageName + " -> null (samsung account hidden)");
                return null;
            }
            if ("com.android.vending".equals(packageName)) {
                return vendingPackageInfo(who, method, args, flags, "getPackageInfoVersioned");
            }
            PackageInfo packageInfo = BlackBoxCore.getBPackageManager()
                    .getPackageInfo(packageName, flags, BlackBoxCore.getUserId());
            if (packageInfo != null) {
                // DevxyzClone 1.1.1 (condition B): same host-signature
                // substitution as GetPackageInfo, in the frozen fork's
                // inline form for this entry point - host-package answers
                // carry the caller's own signatures.
                if (packageName.equals(BlackBoxCore.getHostPkg())
                        && (flags & (0x00000040 | 0x08000000)) != 0) {
                    try {
                        String cur = BlackBoxCore.getAppPackageName();
                        String host = BlackBoxCore.getHostPkg();
                        if (cur != null && host != null && !host.equals(cur)) {
                            // DevxyzClone 1.1.5 (STUDY-KATANA-SIDE §2):
                            // identical meta-querier skip as GetPackageInfo's
                            // replaceSignaturesWithCurrentApp - the
                            // substitution is inlined at this entry point,
                            // so the guard is inlined with it (see
                            // CHANGES-1.1.5.md).
                            if (isMetaFamilyCaller(cur)
                                    || PKG_FACEBOOK_KATANA.equals(cur)) {
                                diagLog("sigSubst SKIPPED meta-querier caller=" + cur
                                        + " q=" + packageName);
                            } else {
                                PackageInfo own = BlackBoxCore.getBPackageManager()
                                        .getPackageInfo(cur, flags, BlackBoxCore.getUserId());
                                if (own != null) {
                                    if (own.signingInfo != null) {
                                        packageInfo.signingInfo = own.signingInfo;
                                    }
                                    if (own.signatures != null && own.signatures.length > 0) {
                                        packageInfo.signatures = own.signatures;
                                    }
                                    diagLog("getPackageInfoVersioned sigSubst applied caller=" + cur
                                            + " q=" + packageName
                                            + " sigHash=" + diagKeyHash(packageInfo.signatures)
                                            + " signingInfoHash=" + diagSigningInfoHash(packageInfo.signingInfo));
                                }
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }
                // DevxyzClone 1.1.5 (STUDY-KATANA-SIDE §5, observation
                // hook 3): same sigAnswer line as GetPackageInfo - this
                // entry point returns the same BPMS answers, so the
                // study's insertion point (after the BPMS answer, before
                // return) applies identically. The real-PM passthrough
                // branch below is not a BPMS answer and stays unlogged.
                if ((flags & (0x00000040 | 0x08000000)) != 0
                        && ("com.mobile.legends".equals(packageName)
                        || packageName.equals(BlackBoxCore.getHostPkg()))) {
                    diagLog("sigAnswer caller=" + BlackBoxCore.getAppPackageName()
                            + " q=" + packageName
                            + " hash=" + diagKeyHash(packageInfo.signatures));
                }
                return packageInfo;
            }
            if (AppSystemEnv.isOpenPackage(packageName)
                    || isWebViewProviderPackage(packageName)) {
                MethodParameterUtils.replaceUserIdIfNeeded(args, args.length - 1);
                Object passthrough = method.invoke(who, args);
                diagProbeAnswer(packageName, passthrough != null, "pm-passthrough");
                // 1.3.4 parity with GetPackageInfo's passthrough branch:
                // a host-package answer must carry the caller's own
                // signatures, never the host's real ones (meta-querier
                // skip included, exactly as the virtual branch above).
                if (passthrough instanceof PackageInfo
                        && packageName.equals(BlackBoxCore.getHostPkg())
                        && shouldAttachSigningInfo(flags)) {
                    try {
                        String cur = BlackBoxCore.getAppPackageName();
                        if (cur != null && !packageName.equals(cur)) {
                            if (isMetaFamilyCaller(cur)
                                    || PKG_FACEBOOK_KATANA.equals(cur)) {
                                diagLog("sigSubst SKIPPED meta-querier caller=" + cur
                                        + " q=" + packageName + " via=getPackageInfoVersioned-passthrough");
                            } else {
                                PackageInfo own = BlackBoxCore.getBPackageManager()
                                        .getPackageInfo(cur, flags, BlackBoxCore.getUserId());
                                if (own != null) {
                                    attachSigningInfo((PackageInfo) passthrough, own);
                                    diagLog("getPackageInfoVersioned sigSubst applied caller=" + cur
                                            + " q=" + packageName
                                            + " via=passthrough sigHash="
                                            + diagKeyHash(((PackageInfo) passthrough).signatures));
                                }
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }
                return passthrough;
            }
            diagProbeAnswer(packageName, false, "pm-hidden");
            return null;
        }
    }

    // Ported: absent from stock NewBlackbox.
    @ProxyMethod("checkSignatures")
    public static class CheckSignatures extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String p1 = (String) args[0];
            String p2 = (String) args[1];
            if (shouldHideFacebookApp(p1) || shouldHideFacebookApp(p2)) {
                diagLog("checkSignatures caller=" + BlackBoxCore.getAppPackageName()
                        + " " + p1 + " vs " + p2 + " -> NO_MATCH (katana hidden)");
                return PackageManager.SIGNATURE_NO_MATCH;
            }
            // Merge adaptation: base49 Samsung gate applied here too.
            if (shouldHideHostSamsungAccountForSamsungHealth(p1)
                    || shouldHideHostSamsungAccountForSamsungHealth(p2)) {
                diagLog("checkSignatures caller=" + BlackBoxCore.getAppPackageName()
                        + " " + p1 + " vs " + p2 + " -> NO_MATCH (samsung account hidden)");
                return PackageManager.SIGNATURE_NO_MATCH;
            }
            // DevxyzClone 1.3.2 (fix 8): if either side is virtual-
            // installed, answer from the VIRTUAL signature sets (genuine
            // certs via BPMS). Forwarding guest names to the real PM
            // answers for host-installed copies - or UNKNOWN_PACKAGE for
            // clone-only apps - so same-signer checks in login SDKs
            // (sharedUserId / signature permission / app-to-app trust)
            // always failed inside clones.
            try {
                int userId = BlackBoxCore.getUserId();
                boolean v1 = p1 != null && BlackBoxCore.get().isInstalled(p1, userId);
                boolean v2 = p2 != null && BlackBoxCore.get().isInstalled(p2, userId);
                if (v1 || v2) {
                    java.util.Set<String> s1 = signatureSet(p1, v1, userId);
                    java.util.Set<String> s2 = signatureSet(p2, v2, userId);
                    int answer;
                    if (s1 == null || s2 == null) {
                        answer = PackageManager.SIGNATURE_UNKNOWN_PACKAGE;
                    } else if (!s1.isEmpty() && s1.equals(s2)) {
                        answer = PackageManager.SIGNATURE_MATCH;
                    } else {
                        answer = PackageManager.SIGNATURE_NO_MATCH;
                    }
                    diagLog("checkSignatures caller=" + BlackBoxCore.getAppPackageName()
                            + " " + p1 + " vs " + p2 + " -> " + answer + " (virtual)");
                    return answer;
                }
            } catch (Throwable t) {
                diagLog("checkSignatures virtual compare FAIL " + t + " -> forward");
            }
            return method.invoke(who, args);
        }
    }

    // 1.3.2 helper for CheckSignatures: genuine cert set for a package.
    // Virtual side from BPMS; host-package side means the caller's own
    // virtual identity (same substitution as GetPackageInfo); open
    // packages from the host PM. Null = unknown package.
    private static java.util.Set<String> signatureSet(String pkg, boolean virtual, int userId) {
        try {
            if (pkg == null) {
                return null;
            }
            PackageInfo info = null;
            int flags = 0x00000040 | 0x08000000; // GET_SIGNATURES | GET_SIGNING_CERTIFICATES
            if (virtual) {
                info = BlackBoxCore.getBPackageManager().getPackageInfo(pkg, flags, userId);
            } else if (pkg.equals(BlackBoxCore.getHostPkg())) {
                String cur = BlackBoxCore.getAppPackageName();
                if (cur != null && !cur.equals(pkg)) {
                    info = BlackBoxCore.getBPackageManager().getPackageInfo(cur, flags, userId);
                }
            } else if (AppSystemEnv.isOpenPackage(pkg) || isWebViewProviderPackage(pkg)) {
                info = BlackBoxCore.getContext().getPackageManager().getPackageInfo(pkg, flags);
            }
            if (info == null) {
                return null;
            }
            java.util.Set<String> out = new java.util.HashSet<>();
            if (info.signingInfo != null && info.signingInfo.getApkContentsSigners() != null) {
                for (android.content.pm.Signature sig : info.signingInfo.getApkContentsSigners()) {
                    out.add(sig.toCharsString());
                }
            }
            if (out.isEmpty() && info.signatures != null) {
                for (android.content.pm.Signature sig : info.signatures) {
                    out.add(sig.toCharsString());
                }
            }
            return out;
        } catch (Throwable ignored) {
            return null;
        }
    }

    // base49: answer with the VIRTUAL uid from the registry. Ours121
    // forwarded to the real PM (replaceFirstAppPkg + invoke), which
    // leaks the real Katana/host uid and confirms host packages exist.
    // Hidden Katana / host Samsung Account answer NameNotFoundException,
    // this API's documented not-installed signal.
    @ProxyMethod("getPackageUid")
    public static class GetPackageUid extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String packageName = args != null && args.length > 0 ? (String) args[0] : null;
            if (packageName == null) {
                return method.invoke(who, args);
            }
            if (shouldHideFacebookApp(packageName)
                    || shouldHideHostSamsungAccountForSamsungHealth(packageName)) {
                diagLog("getPackageUid caller=" + BlackBoxCore.getAppPackageName()
                        + " q=" + packageName + " -> NameNotFound (hidden)");
                throw new PackageManager.NameNotFoundException(packageName);
            }

            int userId = BActivityThread.getUserId();
            if (BlackBoxCore.get().isInstalled(packageName, userId)) {
                ApplicationInfo applicationInfo = BlackBoxCore.getBPackageManager()
                        .getApplicationInfo(packageName, 0, userId);
                if (applicationInfo != null) {
                    return applicationInfo.uid;
                }
                throw new PackageManager.NameNotFoundException(packageName);
            }

            if (BlackBoxCore.getHostPkg().equals(packageName) || AppSystemEnv.isOpenPackage(packageName)) {
                MethodParameterUtils.replaceUserIdIfNeeded(args, args.length - 1);
                return method.invoke(who, args);
            }
            throw new PackageManager.NameNotFoundException(packageName);
        }
    }

    @ProxyMethod("getProviderInfo")
    public static class GetProviderInfo extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ComponentName componentName = (ComponentName) args[0];
            int flags = MethodParameterUtils.toInt(args[1]);
            // Round 4 (ported): Meta provider components stay hidden from
            // clones.
            if (componentName != null && shouldHideFacebookApp(componentName.getPackageName())) {
                diagLog("getProviderInfo caller=" + BlackBoxCore.getAppPackageName()
                        + " cmp=" + componentName.flattenToShortString() + " -> null (katana hidden)");
                return null;
            }
            ProviderInfo providerInfo = BlackBoxCore.getBPackageManager().getProviderInfo(componentName, flags, BlackBoxCore.getUserId());
            if (providerInfo != null)
                return providerInfo;
            if (AppSystemEnv.isOpenPackage(componentName)) {
                MethodParameterUtils.replaceUserIdIfNeeded(args, args.length - 1);
                return method.invoke(who, args);
            }
            return null;
        }
    }

    @ProxyMethod("getReceiverInfo")
    public static class GetReceiverInfo extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ComponentName componentName = (ComponentName) args[0];
            int flags = MethodParameterUtils.toInt(args[1]);
            ActivityInfo receiverInfo = BlackBoxCore.getBPackageManager().getReceiverInfo(componentName, flags, BlackBoxCore.getUserId());
            if (receiverInfo != null)
                return receiverInfo;
            if (AppSystemEnv.isOpenPackage(componentName)) {
                MethodParameterUtils.replaceUserIdIfNeeded(args, args.length - 1);
                return method.invoke(who, args);
            }
            return null;
        }
    }

    @ProxyMethod("getActivityInfo")
    public static class GetActivityInfo extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ComponentName componentName = (ComponentName) args[0];
            int flags = MethodParameterUtils.toInt(args[1]);
            ActivityInfo activityInfo = BlackBoxCore.getBPackageManager().getActivityInfo(componentName, flags, BlackBoxCore.getUserId());
            if (activityInfo != null)
                return activityInfo;
            if (AppSystemEnv.isOpenPackage(componentName)) {
                MethodParameterUtils.replaceUserIdIfNeeded(args, args.length - 1);
                return method.invoke(who, args);
            }
            return null;
        }
    }

    @ProxyMethod("getServiceInfo")
    public static class GetServiceInfo extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ComponentName componentName = (ComponentName) args[0];
            int flags = MethodParameterUtils.toInt(args[1]);
            ServiceInfo serviceInfo = BlackBoxCore.getBPackageManager().getServiceInfo(componentName, flags, BlackBoxCore.getUserId());
            if (serviceInfo != null)
                return serviceInfo;
            if (AppSystemEnv.isOpenPackage(componentName)) {
                MethodParameterUtils.replaceUserIdIfNeeded(args, args.length - 1);
                return method.invoke(who, args);
            }
            return null;
        }
    }

    @ProxyMethod("getInstalledApplications")
    public static class GetInstalledApplications extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int flags = MethodParameterUtils.toInt(args[0]);
            List<ApplicationInfo> installedApplications = BlackBoxCore.getBPackageManager().getInstalledApplications(flags, BlackBoxCore.getUserId());
            // 1.3.4: a caller for whom Katana is hidden must not find it
            // by enumerating installed apps either (the per-package
            // probes already answer hidden; enumeration leaked it).
            if (installedApplications != null && isFacebookAppHiddenFromCurrentApp()) {
                List<ApplicationInfo> filtered = new ArrayList<>(installedApplications.size());
                for (ApplicationInfo ai : installedApplications) {
                    if (ai != null && PKG_FACEBOOK_KATANA.equals(ai.packageName)) {
                        diagLog("getInstalledApplications caller=" + BlackBoxCore.getAppPackageName()
                                + " katana filtered (hidden)");
                        continue;
                    }
                    filtered.add(ai);
                }
                installedApplications = filtered;
            }
            return ParceledListSliceCompat.create(installedApplications);
        }
    }

    @ProxyMethod("getInstalledPackages")
    public static class GetInstalledPackages extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int flags = MethodParameterUtils.toInt(args[0]);
            List<PackageInfo> installedPackages = BlackBoxCore.getBPackageManager().getInstalledPackages(flags, BlackBoxCore.getUserId());
            // 1.3.4: same Katana enumeration filter as
            // getInstalledApplications above.
            if (installedPackages != null && isFacebookAppHiddenFromCurrentApp()) {
                List<PackageInfo> filtered = new ArrayList<>(installedPackages.size());
                for (PackageInfo pi : installedPackages) {
                    if (pi != null && PKG_FACEBOOK_KATANA.equals(pi.packageName)) {
                        diagLog("getInstalledPackages caller=" + BlackBoxCore.getAppPackageName()
                                + " katana filtered (hidden)");
                        continue;
                    }
                    filtered.add(pi);
                }
                installedPackages = filtered;
            }
            return ParceledListSliceCompat.create(installedPackages);
        }
    }

    @ProxyMethod("getApplicationInfo")
    public static class GetApplicationInfo extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String packageName = (String) args[0];

            int flags = MethodParameterUtils.toInt(args[1]);

            // DevxyzClone fix (round 2, ported): the real Facebook app is
            // invisible to clones.
            if (shouldHideFacebookApp(packageName)) {
                return null;
            }

            // base49: host Samsung Account invisible to Samsung Health.
            if (shouldHideHostSamsungAccountForSamsungHealth(packageName)) {
                return null;
            }

            if (PKG_FACEBOOK_KATANA.equals(packageName) || packageName.equals(BlackBoxCore.getHostPkg())
                    || packageName.equals(BlackBoxCore.getAppPackageName())) {
                diagLog("getApplicationInfo caller=" + BlackBoxCore.getAppPackageName()
                        + " q=" + packageName + " flags=" + Integer.toHexString(flags));
            }

            ApplicationInfo applicationInfo = BlackBoxCore.getBPackageManager().getApplicationInfo(packageName, flags, BlackBoxCore.getUserId());
            if (applicationInfo != null) {
                return applicationInfo;
            }
            if (AppSystemEnv.isOpenPackage(packageName)
                    || isWebViewProviderPackage(packageName)) {
                MethodParameterUtils.replaceUserIdIfNeeded(args, args.length - 1);
                Object passthrough = method.invoke(who, args);
                diagProbeAnswer(packageName, passthrough != null, "pm-passthrough");
                return passthrough;
            }
            diagProbeAnswer(packageName, false, "pm-hidden");
            return null;
        }
    }

    @ProxyMethod("queryContentProviders")
    public static class QueryContentProviders extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int flags = MethodParameterUtils.toInt(args[2]);
            List<ProviderInfo> providers = BlackBoxCore.getBPackageManager().
                    queryContentProviders(BlackBoxCore.getAppProcessName(), BlackBoxCore.getBUid(), flags, BlackBoxCore.getUserId());
            return ParceledListSliceCompat.create(providers);
        }
    }

    @ProxyMethod("queryIntentReceivers")
    public static class QueryBroadcastReceivers extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Intent intent = MethodParameterUtils.getFirstParam(args, Intent.class);
            String type = MethodParameterUtils.getFirstParam(args, String.class);
            Integer flags = MethodParameterUtils.getFirstParam(args, Integer.class);
            List<ResolveInfo> resolves = BlackBoxCore.getBPackageManager().queryBroadcastReceivers(intent, flags, type, BActivityThread.getUserId());
            Slog.d(TAG, "queryIntentReceivers count=" + (resolves == null ? 0 : resolves.size()));

            
            if (BuildCompat.isN()) {
                return ParceledListSliceCompat.create(resolves);
            }

            
            return resolves;
        }
    }

    @ProxyMethod("resolveContentProvider")
    public static class ResolveContentProvider extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String authority = (String) args[0];
            int flags = MethodParameterUtils.toInt(args[1]);
            // base49: the public "media" authority is served by the
            // host's BlackBox MediaProvider under its private authority;
            // rewrite the returned ProviderInfo back to the public one.
            if (BlackBoxMediaContract.PUBLIC_AUTHORITY.equals(authority)) {
                ProviderInfo mediaProviderInfo = BlackBoxCore.getPackageManager()
                        .resolveContentProvider(BlackBoxMediaContract.getPrivateAuthority(), flags);
                if (mediaProviderInfo != null) {
                    mediaProviderInfo = new ProviderInfo(mediaProviderInfo);
                    mediaProviderInfo.authority = BlackBoxMediaContract.PUBLIC_AUTHORITY;
                    return mediaProviderInfo;
                }
            }
            // Round 4 (ported): the real Katana PlatformProvider must not
            // leak. The stock fallthrough returns the REAL ProviderInfo
            // for every non-virtual authority, which by itself tells SDKs
            // the Facebook app exists.
            if (isMetaProviderAuthority(authority) && isFacebookAppHiddenFromCurrentApp()) {
                diagLog("resolveContentProvider caller=" + BlackBoxCore.getAppPackageName()
                        + " auth=" + authority + " -> null (meta provider hidden)");
                return null;
            }
            ProviderInfo providerInfo = BlackBoxCore.getBPackageManager().resolveContentProvider(authority, flags, BActivityThread.getUserId());
            if (providerInfo == null) {
                // Port adaptation: the old base re-queried the real PM and
                // suppressed Meta results; this base's fallthrough is the
                // raw method call, so capture its result and apply the
                // same suppression before returning it.
                Object hostOut = method.invoke(who, args);
                if (hostOut instanceof ProviderInfo
                        && isMetaPackage(((ProviderInfo) hostOut).packageName)
                        && isFacebookAppHiddenFromCurrentApp()) {
                    diagLog("resolveContentProvider caller=" + BlackBoxCore.getAppPackageName()
                            + " auth=" + authority + " -> null (meta provider suppressed)");
                    return null;
                }
                return hostOut;
            }
            return providerInfo;
        }
    }

    @ProxyMethod("canRequestPackageInstalls")
    public static class CanRequestPackageInstalls extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceFirstAppPkg(args);
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getPackagesForUid")
    public static class GetPackagesForUid extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int uid = (Integer) args[0];
            if (uid == BlackBoxCore.getHostUid()) {
                args[0] = BActivityThread.getBUid();
                uid = (int) args[0];
            }
            String[] packagesForUid = BlackBoxCore.getBPackageManager().getPackagesForUid(uid);
            Slog.d(TAG, args[0] + " , " + BActivityThread.getAppProcessName() + " GetPackagesForUid: " + Arrays.toString(packagesForUid));
            return packagesForUid;
        }
    }

    @ProxyMethod("getInstallerPackageName")
    public static class GetInstallerPackageName extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            
            return "com.android.vending";
        }
    }

    @ProxyMethod("getSharedLibraries")
    public static class GetSharedLibraries extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            
            return ParceledListSliceCompat.create(new ArrayList<>());
        }
    }

    // base49 stored-state answer inside the ours121 no-throw shell:
    // virtual packages answer their persisted component state (paired
    // with SetComponentEnabledSetting above), open packages pass
    // through, hidden/unknown packages answer DEFAULT with a DiagLog
    // line instead of base49's throw (DevxyzClone 1.1.2 F1).
    @ProxyMethod("getComponentEnabledSetting")
    public static class GetComponentEnabledSetting extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ComponentName componentName = args != null && args.length > 0
                    ? (ComponentName) args[0] : null;
            if (componentName == null) {
                return PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
            }
            String packageName = componentName.getPackageName();
            if (shouldHideFacebookApp(packageName)
                    || shouldHideHostSamsungAccountForSamsungHealth(packageName)) {
                diagLog("getComponentEnabledSetting caller=" + BActivityThread.getAppPackageName()
                        + " q=" + packageName
                        + " cmp=" + componentName.flattenToShortString()
                        + " -> COMPONENT_ENABLED_STATE_DEFAULT (hidden)");
                return PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
            }
            if (packageName != null && BlackBoxCore.get().isInstalled(packageName, BlackBoxCore.getUserId())) {
                return BlackBoxCore.getBPackageManager()
                        .getComponentEnabledSetting(componentName, BlackBoxCore.getUserId());
            }
            if (AppSystemEnv.isOpenPackage(componentName)) {
                MethodParameterUtils.replaceUserIdIfNeeded(args, args.length - 1);
                return method.invoke(who, args);
            }
            diagLog("getComponentEnabledSetting caller=" + BActivityThread.getAppPackageName()
                    + " q=" + packageName
                    + " cmp=" + componentName.flattenToShortString()
                    + " -> COMPONENT_ENABLED_STATE_DEFAULT (1.1.2: default returned, no throw)");
            return PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
        }
    }





    @ProxyMethod("checkPermission")
    public static class SimpleAudioPermissionHook extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String permission = (String) args[0];
            String packageName = (String) args[1];
            
            
            if (isAudioPermission(permission)) {
                Slog.d(TAG, "SimpleAudioPermissionHook: Granting audio permission: " + permission + " to " + packageName);
                return PackageManager.PERMISSION_GRANTED;
            }

            
            if (isStorageOrMediaPermission(permission)) {
                Slog.d(TAG, "SimpleAudioPermissionHook: Granting storage/media permission: " + permission + " to " + packageName);
                return PackageManager.PERMISSION_GRANTED;
            }
            
            
            if (isNotificationOrXiaomiPermission(permission)) {
                Slog.d(TAG, "SimpleAudioPermissionHook: Granting notification/Xiaomi permission: " + permission + " to " + packageName);
                return PackageManager.PERMISSION_GRANTED;
            }


            // DevxyzClone 1.1.8 (STUDY-GRAPH-NETWORK KP-1): the network
            // branch this PM-level twin never got - 1.1.7 branched
            // CheckSelfPermission (below) and the AMS hooks, but this
            // hook still forwarded checkPermission(INTERNET, guestPkg)
            // to the real PM under the guest's own package name, which
            // answers DENIED on any clone-only install. That fall-through
            // is what silently gates Moonton's account UI: ML's
            // EntryPoint.CheckPrerequest consults
            // PackageManager.checkPermission(INTERNET, ownPkg) before
            // the Accountkit UI may open. Same branch shape as Port A.
            if (isNetworkPermission(permission)) {
                Slog.d(TAG, "SimpleAudioPermissionHook: Granting network permission: " + permission + " to " + packageName);
                diagNetGrantOnce("checkPermission(PM)", permission, packageName);
                return PackageManager.PERMISSION_GRANTED;
            }


            return method.invoke(who, args);
        }
    }

    // DevxyzClone 1.2.0 (ZiTanIOI ed61551): checkUidPermission twin of the
    // 1.1.8 checkPermission branch - network granted in-container, other
    // permissions forwarded with the virtual uid mapped to the host uid
    // (the real PM cannot answer for a virtual uid).
    @ProxyMethod("checkUidPermission")
    public static class CheckUidPermission extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String permission = args != null && args.length > 0 && args[0] instanceof String
                    ? (String) args[0] : null;
            if (isNetworkPermission(permission)) {
                diagNetGrantOnce("checkUidPermission(PM)", permission, null);
                return PackageManager.PERMISSION_GRANTED;
            }
            MethodParameterUtils.replaceAppUid(args);
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("checkSelfPermission")
    public static class CheckSelfPermission extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String permission = (String) args[0];
            String packageName = (String) args[1];
            
            
            if (isAudioPermission(permission)) {
                Slog.d(TAG, "CheckSelfPermission: Granting audio permission: " + permission + " to " + packageName);
                return PackageManager.PERMISSION_GRANTED;
            }

            
            if (isStorageOrMediaPermission(permission)) {
                Slog.d(TAG, "CheckSelfPermission: Granting storage/media permission: " + permission + " to " + packageName);
                return PackageManager.PERMISSION_GRANTED;
            }
            
            
            if (isNotificationOrXiaomiPermission(permission)) {
                Slog.d(TAG, "CheckSelfPermission: Granting notification/Xiaomi permission: " + permission + " to " + packageName);
                return PackageManager.PERMISSION_GRANTED;
            }


            // DevxyzClone 1.1.7 (STUDY-RESEARCH-GAPS Lead A / PR #48 port):
            // the network branch this hook never had - without it a guest's
            // checkSelfPermission(INTERNET, guestPkg) falls through to the
            // real PM under the guest's own package name, and a DENIED
            // answer there is the documented cause of in-guest WebView
            // ERR_CACHE_MISS / blocked network loads on Android 15/16.
            if (isNetworkPermission(permission)) {
                Slog.d(TAG, "CheckSelfPermission: Granting network permission: " + permission + " to " + packageName);
                diagNetGrantOnce("checkSelfPermission(PM)", permission, packageName);
                return PackageManager.PERMISSION_GRANTED;
            }


            return method.invoke(who, args);
        }
    }

    @ProxyMethod("shouldShowRequestPermissionRationale")
    public static class ShouldShowRequestPermissionRationale extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String permission = (String) args[0];
            String packageName = (String) args[1];
            
            
            if (isAudioPermission(permission)) {
                Slog.d(TAG, "ShouldShowRequestPermissionRationale: Not showing rationale for audio permission: " + permission);
                return false;
            }

            
            if (isStorageOrMediaPermission(permission)) {
                Slog.d(TAG, "ShouldShowRequestPermissionRationale: Not showing rationale for storage/media permission: " + permission);
                return false;
            }
            
            
            if (isNotificationOrXiaomiPermission(permission)) {
                Slog.d(TAG, "ShouldShowRequestPermissionRationale: Not showing rationale for notification/Xiaomi permission: " + permission);
                return false;
            }
            
            
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("requestPermissions")
    public static class RequestPermissions extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String[] permissions = (String[]) args[0];
            String packageName = (String) args[1];
            
            
            
            if (permissions != null) {
                Slog.d(TAG, "RequestPermissions: Allowing permission request flow for: " + java.util.Arrays.toString(permissions));
            }
            
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getDrawable")
    public static class DisableIconLoading extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            
            Slog.d(TAG, "Blocking icon loading to prevent resource errors");
            return null; 
        }
    }

    
    private static boolean isStorageOrMediaPermission(String permission) {
        if (permission == null) return false;
        
        if (permission.equals(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                || permission.equals(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
            return true;
        }
        
        if (permission.equals(android.Manifest.permission.READ_MEDIA_AUDIO)
                || permission.equals(android.Manifest.permission.READ_MEDIA_VIDEO)
                || permission.equals(android.Manifest.permission.READ_MEDIA_IMAGES)
                || permission.equals("android.permission.READ_MEDIA_VISUAL")
                || permission.equals("android.permission.READ_MEDIA_AURAL")
                || permission.equals(android.Manifest.permission.ACCESS_MEDIA_LOCATION)) {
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

    
    // DevxyzClone 1.1.7 (STUDY-RESEARCH-GAPS Lead A / PR #48 port):
    // the network permission set, mirroring the isNetworkPermission()
    // helper reinstated in IActivityManagerProxy.
    private static boolean isNetworkPermission(String permission) {
        if (permission == null) return false;
        return permission.equals(android.Manifest.permission.INTERNET)
                || permission.equals(android.Manifest.permission.ACCESS_NETWORK_STATE)
                || permission.equals(android.Manifest.permission.ACCESS_WIFI_STATE)
                || permission.equals(android.Manifest.permission.CHANGE_NETWORK_STATE)
                || permission.equals(android.Manifest.permission.CHANGE_WIFI_STATE)
                || permission.equals(android.Manifest.permission.CHANGE_WIFI_MULTICAST_STATE);
    }


    private static boolean isAudioPermission(String permission) {
        if (permission == null) return false;
        return permission.equals(android.Manifest.permission.RECORD_AUDIO)
                || permission.equals(android.Manifest.permission.CAPTURE_AUDIO_OUTPUT)
                || permission.equals(android.Manifest.permission.MODIFY_AUDIO_SETTINGS)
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
    
    
    private static boolean isNotificationOrXiaomiPermission(String permission) {
        if (permission == null) return false;
        
        
        if (permission.equals("android.permission.POST_NOTIFICATIONS")) {
            return true;
        }
        
        
        if (permission.equals("miui.permission.USE_INTERNAL_GENERAL_API") ||
            permission.equals("miui.permission.OPTIMIZE_POWER") ||
            permission.equals("miui.permission.RUN_IN_BACKGROUND") ||
            permission.equals("miui.permission.POST_NOTIFICATIONS") ||
            permission.equals("miui.permission.AUTO_START") ||
            permission.equals("miui.permission.BACKGROUND_POPUP_WINDOW") ||
            permission.equals("miui.permission.SHOW_WHEN_LOCKED") ||
            permission.equals("miui.permission.TURN_SCREEN_ON")) {
            return true;
        }
        
        return false;
    }

    @ProxyMethod("setSplashScreenTheme")
    public static class SetSplashScreenTheme extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            
            
            
            String packageName = args.length > 0 ? (String) args[0] : "unknown";
            Slog.d(TAG, "SetSplashScreenTheme: Bypassing UID check for package: " + packageName);
            
            
            boolean isXiaomi = BuildCompat.isMIUI() || 
                              Build.MANUFACTURER.toLowerCase().contains("xiaomi") ||
                              Build.BRAND.toLowerCase().contains("xiaomi") ||
                              Build.DISPLAY.toLowerCase().contains("hyperos");
                              
            if (isXiaomi) {
                Slog.d(TAG, "SetSplashScreenTheme: Detected Xiaomi/HyperOS, using enhanced bypass");
                
                return null;
            }
            
            
            try {
                return method.invoke(who, args);
            } catch (SecurityException e) {
                Slog.w(TAG, "SetSplashScreenTheme: SecurityException caught, bypassing: " + e.getMessage());
                return null;
            } catch (Exception e) {
                
                if (e.getCause() instanceof SecurityException) {
                    Slog.w(TAG, "SetSplashScreenTheme: SecurityException (wrapped) caught, bypassing: " + e.getCause().getMessage());
                    return null;
                }
                throw e; 
            }
        }
    }

    
    public static class XiaomiSecurityBypass extends MethodHook {
        private static final String[] XIAOMI_SECURITY_METHODS = {
            "setApplicationEnabledSetting",
            "setComponentEnabledSetting", 
            "setInstallLocation",
            "setInstallerPackageName",
            "setPackageStoppedState",
            "setSystemAppState",
            "setApplicationCategoryHint",
            "setApplicationHiddenSettingAsUser",
            "setBlockUninstallForUser",
            "setDefaultBrowserPackageNameAsUser",
            "setDistractingPackageRestrictionsAsUser",
            "setPackagesSuspendedAsUser",
            "setUpdateAvailable",
            "setRequiredForSystemUser",
            "setSystemAppHiddenUntilInstalled",
            "setHarmfulAppWarningEnabled",
            "setKeepUninstalledPackages",
            "verifyIntentFilter",
            "verifyPendingInstall",
            "extendVerificationTimeout",
            "setDefaultHomeActivity",
            "resetApplicationPreferences",
            "clearApplicationProfileData",
            "clearApplicationUserData",
            "deleteApplicationCacheFiles",
            "deleteApplicationCacheFilesAsUser",
            "freeStorageAndNotify",
            "freeStorage",
            "movePackage",
            "movePackageToSd",
            "movePrimaryStorage"
        };

        @Override
        public boolean isEnable() {
            
            return BuildCompat.isMIUI() || 
                   Build.MANUFACTURER.toLowerCase().contains("xiaomi") ||
                   Build.BRAND.toLowerCase().contains("xiaomi") ||
                   Build.DISPLAY.toLowerCase().contains("hyperos");
        }

        @Override
        public String getMethodName() {
            return null; 
        }

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String methodName = method.getName();
            
            
            for (String securityMethod : XIAOMI_SECURITY_METHODS) {
                if (securityMethod.equals(methodName)) {
                    Slog.d(TAG, "XiaomiSecurityBypass: Intercepting " + methodName + " on Xiaomi/HyperOS");
                    
                    
                    if (method.getReturnType() == void.class) {
                        return null;
                    }
                    
                    else if (method.getReturnType() == boolean.class) {
                        return true;
                    }
                    
                    else if (method.getReturnType() == int.class) {
                        return 0;
                    }
                    
                    else {
                        return null;
                    }
                }
            }
            
            
            try {
                return method.invoke(who, args);
            } catch (SecurityException e) {
                Slog.w(TAG, "XiaomiSecurityBypass: SecurityException in " + methodName + ", bypassing: " + e.getMessage());
                
                if (method.getReturnType() == boolean.class) {
                    return false;
                } else if (method.getReturnType() == int.class) {
                    return -1;
                } else {
                    return null;
                }
            } catch (Exception e) {
                if (e.getCause() instanceof SecurityException) {
                    Slog.w(TAG, "XiaomiSecurityBypass: SecurityException (wrapped) in " + methodName + ", bypassing: " + e.getCause().getMessage());
                    if (method.getReturnType() == boolean.class) {
                        return false;
                    } else if (method.getReturnType() == int.class) {
                        return -1;
                    } else {
                        return null;
                    }
                }
                throw e;
            }
        }
    }
}
