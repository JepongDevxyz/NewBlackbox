package top.niunaijun.blackbox.fake.service;

import android.content.pm.PackageManager;

import java.lang.reflect.Method;

import black.android.app.BRActivityThread;
import black.android.app.BRContextImpl;
import black.android.os.BRServiceManager;
import black.android.permission.BRIPermissionManagerStub;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;
import top.niunaijun.blackbox.fake.service.base.PkgMethodProxy;
import top.niunaijun.blackbox.fake.service.base.ValueMethodProxy;
import top.niunaijun.blackbox.utils.DiagLog;
import top.niunaijun.blackbox.utils.MethodParameterUtils;
import top.niunaijun.blackbox.utils.Reflector;
import top.niunaijun.blackbox.utils.compat.BuildCompat;


public class IPermissionManagerProxy extends BinderInvocationStub {
    public static final String TAG = "IPermissionManagerProxy";
    // 1.3.2: network grant answers logged once per process per entry.
    private static final java.util.Set<String> sNetGrantLogged =
            java.util.Collections.synchronizedSet(new java.util.HashSet<String>());

    private static void diagNetGrantOnce(String entry, Object permission) {
        if (sNetGrantLogged.add(entry + "|" + permission)) {
            DiagLog.log(entry + " NET granted perm=" + permission);
        }
    }

    private static final String P = "permissionmgr";

    public IPermissionManagerProxy() {
        super(BRServiceManager.get().getService(P));
    }

    @Override
    protected Object getWho() {
        return BRIPermissionManagerStub.get().asInterface(BRServiceManager.get().getService(P));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        // DevxyzClone 1.3.2: guarded per step - a throw between service
        // replacement and the sPermissionManager set used to leave a
        // live hook-less proxy answering permission checks raw.
        try {
            replaceSystemService("permissionmgr");
        } catch (Throwable t) {
            DiagLog.log("iperm inject replaceSystemService FAIL " + t);
        }
        try {
            BRActivityThread.getWithException()._set_sPermissionManager(proxyInvocation);
        } catch (Throwable t) {
            DiagLog.log("iperm inject sPermissionManager set FAIL " + t);
        }
    }

    @Override
    protected void onBindMethod() {
        super.onBindMethod();
        addMethodHook(new ValueMethodProxy("addPermissionAsync", true));
        addMethodHook(new ValueMethodProxy("addPermission", true));
        addMethodHook(new ValueMethodProxy("performDexOpt", true));
        addMethodHook(new ValueMethodProxy("performDexOptIfNeeded", false));
        addMethodHook(new ValueMethodProxy("performDexOptSecondary", true));
        addMethodHook(new ValueMethodProxy("addOnPermissionsChangeListener", 0));
        addMethodHook(new ValueMethodProxy("removeOnPermissionsChangeListener", 0));
        addMethodHook(new ValueMethodProxy("checkDeviceIdentifierAccess", false));
        addMethodHook(new PkgMethodProxy("shouldShowRequestPermissionRationale"));
        if (BuildCompat.isOreo()) {
            addMethodHook(new ValueMethodProxy("notifyDexLoad", 0));
            addMethodHook(new ValueMethodProxy("notifyPackageUse", 0));
            addMethodHook(new ValueMethodProxy("setInstantAppCookie", false));
            addMethodHook(new ValueMethodProxy("isInstantApp", false));
        }
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    // DevxyzClone 1.2.0 (ZiTanIOI ed61551): the virtual package/uid does not
    // exist in the real PMS, so permission queries through permissionmgr were
    // answered DENIED - WebView then sets blockNetworkLoads=true and every
    // page fails net::ERR_CACHE_MISS. Network permissions are granted
    // in-container (same policy as the AMS/PM branches from 1.1.7/1.1.8);
    // everything else is forwarded with guest pkg/uid mapped to the host's.
    @ProxyMethod("checkPermission")
    public static class CheckPermission extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (args != null && args.length > 0 && args[0] instanceof String
                    && isNetworkPermission((String) args[0])) {
                diagNetGrantOnce("checkPermission(permMgr)", args[0]);
                return PackageManager.PERMISSION_GRANTED;
            }
            MethodParameterUtils.replaceFirstAppPkg(args);
            MethodParameterUtils.replaceAppUid(args);
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("checkUidPermission")
    public static class CheckUidPermission extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (args != null && args.length > 0 && args[0] instanceof String
                    && isNetworkPermission((String) args[0])) {
                diagNetGrantOnce("checkUidPermission(permMgr)", args[0]);
                return PackageManager.PERMISSION_GRANTED;
            }
            MethodParameterUtils.replaceAppUid(args);
            return method.invoke(who, args);
        }
    }

    private static boolean isNetworkPermission(String permission) {
        return android.Manifest.permission.INTERNET.equals(permission)
                || android.Manifest.permission.ACCESS_NETWORK_STATE.equals(permission)
                || android.Manifest.permission.ACCESS_WIFI_STATE.equals(permission)
                || android.Manifest.permission.CHANGE_NETWORK_STATE.equals(permission)
                || android.Manifest.permission.CHANGE_WIFI_STATE.equals(permission)
                || android.Manifest.permission.CHANGE_WIFI_MULTICAST_STATE.equals(permission);
    }

}
