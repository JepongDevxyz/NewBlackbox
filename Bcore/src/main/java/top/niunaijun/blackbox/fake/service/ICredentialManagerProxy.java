package top.niunaijun.blackbox.fake.service;

import android.os.IBinder;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.List;

import black.android.os.BRServiceManager;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.utils.DiagLog;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;
import top.niunaijun.blackbox.utils.Slog;

public class ICredentialManagerProxy extends BinderInvocationStub {
    public static final String TAG = "ICredentialManagerProxy";
    public static final String CREDENTIAL_SERVICE = "credential";

    public ICredentialManagerProxy() {
        super(BRServiceManager.get().getService(CREDENTIAL_SERVICE));
    }

    @Override
    protected Object getWho() {
        try {
            IBinder binder = BRServiceManager.get().getService(CREDENTIAL_SERVICE);
            if (binder == null) return null;
            Class<?> stubClass = Class.forName("android.credentials.ICredentialManager$Stub");
            Method asInterface = stubClass.getMethod("asInterface", IBinder.class);
            return asInterface.invoke(null, binder);
        } catch (Throwable e) {
            Slog.d(TAG, "getWho error: " + e.getMessage());
            return null;
        }
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        if (BRServiceManager.get().getService(CREDENTIAL_SERVICE) != null) {
            replaceSystemService(CREDENTIAL_SERVICE);
            Slog.d(TAG, "Hooked CredentialManagerService");
        } else {
            Slog.d(TAG, "Skipping CredentialManagerService hook (service not found)");
        }
    }

    @Override
    public boolean isBadEnv() {
        IBinder binder = BRServiceManager.get().getService(CREDENTIAL_SERVICE);
        return binder != null && binder != this;
    }

    @ProxyMethod("executeGetCredential")
    public static class ExecuteGetCredential extends MethodHook {
        private static final String PERM_MARKER = "CREDENTIAL_MANAGER_SET_ALLOWED_PROVIDERS";

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            // 1.3.4: every credential decision on record - caller,
            // provider/option types, lane, result. No tokens, no
            // request payloads.
            java.util.List<String> optionTypes = credentialOptionTypes(args);
            String caller = null;
            try {
                caller = BActivityThread.getAppPackageName();
            } catch (Throwable ignored) {
            }
            boolean googleId = isGoogleIdRequest(optionTypes);
            DiagLog.log("executeGetCredential caller=" + caller
                    + " types=" + optionTypes
                    + " googleId=" + googleId
                    + " stage=enter");
            if (who == null) {
                DiagLog.log("executeGetCredential caller=" + caller
                        + " types=" + optionTypes + " result=default who=null");
                return defaultReturnValue(method);
            }

            // 1.3.4 fail-fast Google ID: the host Credential Manager
            // would answer under the HOST identity (host package was
            // substituted by sanitizeArgs), so a Google ID token minted
            // here can never validate for the guest app - it only
            // delays/confuses the SDK. Answer NO_CREDENTIAL through the
            // request's own callback (the same clean mechanism the
            // SecurityException path below already uses) so the SDK
            // falls back to GoogleSignIn / web immediately. Only fail
            // fast when the callback was actually found and answered;
            // otherwise fall through to the host lane loudly rather
            // than hang the caller.
            if (googleId) {
                Object callback = findGetCredentialCallback(args);
                boolean answered = callback != null && trySendCallbackError(callback,
                        "no Google ID credential available in container");
                DiagLog.log("executeGetCredential GOOGLE-ID caller=" + caller
                        + " types=" + optionTypes
                        + " result=" + (answered
                                ? "fail-fast NO_CREDENTIAL (SDK fallback)"
                                : "HOST-LANE identity=host callback-unavailable"));
                if (answered) {
                    return defaultReturnValue(method);
                }
            } else {
                DiagLog.log("executeGetCredential HOST-LANE caller=" + caller
                        + " types=" + optionTypes
                        + " identity=hostPkg=" + BlackBoxCore.getHostPkg()
                        + " (credential, if any, is host-identity)");
            }

            sanitizeArgs(args);

            try {
                return method.invoke(who, args);
            } catch (InvocationTargetException ite) {
                Throwable cause = ite.getTargetException();
                if (isAllowedProvidersSecurityException(cause)) {
                    Slog.w(TAG, "Swallowing CredentialManager SecurityException (" + PERM_MARKER + ") to prevent app crash");

                    Object callback = findGetCredentialCallback(args);
                    if (callback != null) {
                        trySendCallbackError(callback, String.valueOf(cause.getMessage()));
                    }

                    return defaultReturnValue(method);
                }
                throw cause;
            }
        }

        private static boolean isAllowedProvidersSecurityException(Throwable t) {
            if (!(t instanceof SecurityException)) return false;
            String msg = t.getMessage();
            return msg != null && msg.contains(PERM_MARKER);
        }

        private static void sanitizeArgs(Object[] args) {
            if (args == null) return;

            for (int i = 0; i < args.length; i++) {
                Object arg = args[i];
                if (arg == null) continue;

                if (arg instanceof String) {
                    String pkg = (String) arg;
                    if (pkg != null && !pkg.equals(BlackBoxCore.getHostPkg()) && looksLikePackageName(pkg)) {
                        args[i] = BlackBoxCore.getHostPkg();
                    }
                    continue;
                }

                if (arg instanceof List) {
                    List<?> list = (List<?>) arg;
                    if (!list.isEmpty() && looksLikePackageNameList(list)) {
                        args[i] = Collections.emptyList();
                    }
                    continue;
                }

                String className = arg.getClass().getName();
                if (className.startsWith("android.credentials.") && className.contains("GetCredentialRequest")) {
                    clearAllowedProvidersFields(arg);
                }
            }
        }

        private static boolean looksLikePackageName(String s) {
            return s.indexOf('.') > 0 && s.indexOf(' ') < 0;
        }

        private static boolean looksLikePackageNameList(List<?> list) {
            for (Object o : list) {
                if (!(o instanceof String)) return false;
                if (!looksLikePackageName((String) o)) return false;
            }
            return true;
        }

        private static void clearAllowedProvidersFields(Object request) {
            Class<?> c = request.getClass();
            while (c != null && c != Object.class) {
                try {
                    for (Field f : c.getDeclaredFields()) {
                        String name = f.getName();
                        if (name == null) continue;
                        if (!name.toLowerCase().contains("allowed")) continue;
                        if (!List.class.isAssignableFrom(f.getType())) continue;

                        f.setAccessible(true);
                        f.set(request, Collections.emptyList());
                    }
                } catch (Throwable ignored) {
                }
                c = c.getSuperclass();
            }
        }

        private static Object findGetCredentialCallback(Object[] args) {
            if (args == null) return null;
            for (Object arg : args) {
                if (arg == null) continue;
                Class<?> c = arg.getClass();
                for (Class<?> iface : c.getInterfaces()) {
                    if (iface == null) continue;
                    String name = iface.getName();
                    if (name == null) continue;
                    if (name.equals("android.credentials.IGetCredentialCallback")) {
                        return arg;
                    }
                }
                if (c.getName().contains("IGetCredentialCallback")) {
                    return arg;
                }
            }
            return null;
        }

        private static boolean trySendCallbackError(Object callback, String message) {
            try {
                for (Method m : callback.getClass().getMethods()) {
                    if (!"onError".equals(m.getName())) continue;
                    Class<?>[] pt = m.getParameterTypes();
                    if (pt.length == 2 && pt[0] == String.class && pt[1] == String.class) {
                        m.invoke(callback, "android.credentials.GetCredentialException.TYPE_NO_CREDENTIAL", message);
                        return true;
                    }
                    if (pt.length == 2 && pt[0] == String.class && CharSequence.class.isAssignableFrom(pt[1])) {
                        m.invoke(callback, "android.credentials.GetCredentialException.TYPE_NO_CREDENTIAL", message);
                        return true;
                    }
                }
            } catch (Throwable e) {
                Slog.d(TAG, "Failed to report CredentialManager error to callback: " + e.getMessage());
            }
            return false;
        }

        // 1.3.4: option/provider types of a GetCredentialRequest,
        // read reflectively (the request/option classes are framework
        // types whose exact shape varies by API level). Types only -
        // never option payloads.
        static java.util.List<String> credentialOptionTypes(Object[] args) {
            java.util.List<String> types = new java.util.ArrayList<>();
            if (args == null) {
                return types;
            }
            for (Object arg : args) {
                if (arg == null) {
                    continue;
                }
                String className = arg.getClass().getName();
                if (!className.contains("GetCredentialRequest")
                        && !className.contains("CredentialOption")) {
                    continue;
                }
                try {
                    Object options = null;
                    for (String getter : new String[]{
                            "getCredentialOptions", "getOptions", "getCredentialOption"}) {
                        try {
                            Method m = arg.getClass().getMethod(getter);
                            options = m.invoke(arg);
                            break;
                        } catch (Throwable ignored) {
                        }
                    }
                    if (options instanceof List) {
                        for (Object option : (List<?>) options) {
                            if (option != null) {
                                types.add(optionTypeName(option));
                            }
                        }
                    } else if (options != null) {
                        types.add(optionTypeName(options));
                    } else if (className.contains("CredentialOption")) {
                        types.add(optionTypeName(arg));
                    }
                } catch (Throwable ignored) {
                }
            }
            return types;
        }

        private static String optionTypeName(Object option) {
            String type = null;
            try {
                Object t = option.getClass().getMethod("getType").invoke(option);
                if (t instanceof String) {
                    type = (String) t;
                }
            } catch (Throwable ignored) {
            }
            return option.getClass().getSimpleName()
                    + (type != null ? "(" + type + ")" : "");
        }

        static boolean isGoogleIdRequest(java.util.List<String> optionTypes) {
            if (optionTypes == null) {
                return false;
            }
            for (String t : optionTypes) {
                if (t == null) {
                    continue;
                }
                String lower = t.toLowerCase();
                if (lower.contains("getgoogleidoption")
                        || lower.contains("googleid")
                        || lower.contains("google_id")
                        || lower.contains("type_google_id")) {
                    return true;
                }
            }
            return false;
        }

        static Object defaultReturnValue(Method method) {
            Class<?> rt = method.getReturnType();
            if (rt == void.class) return null;
            if (!rt.isPrimitive()) return null;
            if (rt == boolean.class) return false;
            if (rt == byte.class) return (byte) 0;
            if (rt == short.class) return (short) 0;
            if (rt == int.class) return 0;
            if (rt == long.class) return 0L;
            if (rt == float.class) return 0f;
            if (rt == double.class) return 0d;
            if (rt == char.class) return (char) 0;
            return null;
        }
    }

    // 1.3.4: DiagLog-only hooks for the remaining execute*/prepare*
    // entry points. Behavior is unchanged (straight host forward, as
    // when unhooked); the point is that a login flow using them is
    // visible, with its option types, instead of silent. A hook name
    // the running Android does not have is simply never invoked.
    private static Object diagForward(String entry, Object who, Method method, Object[] args)
            throws Throwable {
        String caller = null;
        try {
            caller = BActivityThread.getAppPackageName();
        } catch (Throwable ignored) {
        }
        DiagLog.log(entry + " caller=" + caller
                + " types=" + ExecuteGetCredential.credentialOptionTypes(args)
                + " lane=host-forward identity=hostPkg=" + BlackBoxCore.getHostPkg());
        if (who == null) {
            return ExecuteGetCredential.defaultReturnValue(method);
        }
        return method.invoke(who, args);
    }

    @ProxyMethod("executeCreateCredential")
    public static class ExecuteCreateCredential extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return diagForward("executeCreateCredential", who, method, args);
        }
    }

    @ProxyMethod("executeClearCredentialState")
    public static class ExecuteClearCredentialState extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return diagForward("executeClearCredentialState", who, method, args);
        }
    }

    @ProxyMethod("prepareGetCredential")
    public static class PrepareGetCredential extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return diagForward("prepareGetCredential", who, method, args);
        }
    }

    @ProxyMethod("prepareCreateCredential")
    public static class PrepareCreateCredential extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return diagForward("prepareCreateCredential", who, method, args);
        }
    }
}
