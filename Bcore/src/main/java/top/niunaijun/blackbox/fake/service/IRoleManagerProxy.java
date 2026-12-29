package top.niunaijun.blackbox.fake.service;

import android.app.role.RoleManager;
import android.content.Context;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import black.android.app.role.BRIRoleManagerStub;
import black.android.os.BRServiceManager;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;
import top.niunaijun.blackbox.utils.DiagLog;
import top.niunaijun.blackbox.utils.MethodParameterUtils;
import top.niunaijun.blackbox.utils.Slog;

public class IRoleManagerProxy extends BinderInvocationStub {
    public IRoleManagerProxy() {
        super(BRServiceManager.get().getService(Context.ROLE_SERVICE));
    }

    @Override
    protected Object getWho() {
        return BRIRoleManagerStub.get().asInterface(BRServiceManager.get().getService(Context.ROLE_SERVICE));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(Context.ROLE_SERVICE);
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @ProxyMethod("isRoleAvailable")
    public static class IsRoleAvailable extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (isGuestBrowserRole(args)) {
                Slog.d(TAG, "Browser role is available to guest " + getGuestPackage());
                return true;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("isRoleAvailableAsUser")
    public static class IsRoleAvailableAsUser extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (isGuestBrowserRole(args)) {
                Slog.d(TAG, "Browser role is available to guest " + getGuestPackage());
                return true;
            }
            return method.invoke(who, args);
        }
    }

    // DevxyzClone 1.1.2 observation (grafted into base49 IsRoleHeld hooks,
    // which already answer false): one DiagLog line per (method, role) per
    // process, so a test round can prove the proxy answered the exact call
    // that used to kill the guest, without flooding on UI recomposition.
    private static final Set<String> sRoleHeldLogged = new HashSet<>();

    private static void logRoleHeld(String name, Object[] args) {
        try {
            String role = (args != null && args.length > 0) ? String.valueOf(args[0]) : "?";
            String key = name + "|" + role;
            synchronized (sRoleHeldLogged) {
                if (sRoleHeldLogged.add(key)) {
                    DiagLog.log("roleManager " + name
                            + " caller=" + BActivityThread.getAppPackageName()
                            + " role=" + role
                            + " -> false (1.1.2 proxy)");
                }
            }
        } catch (Throwable ignored) {
        }
    }

    @ProxyMethod("isRoleHeld")
    public static class IsRoleHeld extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            logRoleHeld("isRoleHeld", args);
            return false;
        }
    }

    @ProxyMethod("isRoleHeldAsUser")
    public static class IsRoleHeldAsUser extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            logRoleHeld("isRoleHeldAsUser", args);
            return false;
        }
    }

    @ProxyMethod("getRoleHoldersAsUser")
    public static class GetRoleHoldersAsUser extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return Collections.emptyList();
        }
    }

    @ProxyMethod("getRoleHolders")
    public static class GetRoleHolders extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return Collections.emptyList();
        }
    }

    private static boolean isGuestBrowserRole(Object[] args) {
        return args != null && args.length > 0
                && RoleManager.ROLE_BROWSER.equals(args[0])
                && getGuestPackage() != null;
    }

    private static String getGuestPackage() {
        String packageName = BActivityThread.getAppPackageName();
        int userId = BActivityThread.getUserId();
        return packageName != null && BlackBoxCore.get().isInstalled(packageName, userId)
                ? packageName : null;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        try {
            MethodParameterUtils.replaceSequenceAppPkg(args, 1);
            MethodParameterUtils.replaceLastUid(args);
            return super.invoke(proxy, method, args);
        } catch (SecurityException e) {
            Slog.w(TAG, "RoleManager invoke: SecurityException in " + method.getName() + ", returning sandbox-safe default", e);
            return getDefaultReturnValue(method);
        }
    }

    private Object getDefaultReturnValue(Method method) {
        Class<?> returnType = method.getReturnType();
        if (returnType == boolean.class || returnType == Boolean.class) {
            return false;
        }
        if (returnType == int.class || returnType == Integer.class) {
            return 0;
        }
        if (returnType == long.class || returnType == Long.class) {
            return 0L;
        }
        if (returnType.isAssignableFrom(Collections.emptyList().getClass())
                || java.util.List.class.isAssignableFrom(returnType)) {
            return Collections.emptyList();
        }
        return null;
    }
}
