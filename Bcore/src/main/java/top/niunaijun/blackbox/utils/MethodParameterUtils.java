package top.niunaijun.blackbox.utils;

import java.util.Arrays;
import java.util.HashSet;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;

public class MethodParameterUtils {

    public static <T> T getFirstParam(Object[] args, Class<T> tClass) {
        if (args == null) {
            return null;
        }
        int index = BzArrayUtils.indexOfFirst(args, tClass);
        if (index != -1) {
            return (T) args[index];
        }
        return null;
    }

    public static String replaceFirstAppPkg(Object[] args) {
        if (args == null) {
            return null;
        }
        for (int i = 0; i < args.length; i++) {
            if (args[i] instanceof String) {
                String value = (String) args[i];
                if (BlackBoxCore.get().isInstalled(value, BlackBoxCore.getUserId())) {
                    args[i] = BlackBoxCore.getHostPkg();
                    return value;
                }
            }
        }
        return null;
    }

    public static void replaceAllAppPkg(Object[] args) {
        if (args == null) {
            return;
        }
        for (int i = 0; i < args.length; i++) {
            if (args[i] == null)
                continue;
            if (args[i] instanceof String) {
                String value = (String) args[i];
                if (BlackBoxCore.get().isInstalled(value, BlackBoxCore.getUserId())) {
                    args[i] = BlackBoxCore.getHostPkg();
                }
            }
        }
    }

    public static void replaceFirstUid(Object[] args) {
        if (args == null)
            return;
        for (int i = 0; i < args.length; i++) {
            if (args[i] instanceof Integer) {
                int uid = (int) args[i];
                if (uid == BlackBoxCore.getBUid()) {
                    args[i] = BlackBoxCore.getHostUid();
                }
            }
        }
    }

    public static void replaceLastUid(Object[] args) {
        int index = BzArrayUtils.indexOfLast(args, Integer.class);
        if (index != -1) {
            int uid = (int) args[index];
            if (uid == BlackBoxCore.getBUid()) {
                args[index] = BlackBoxCore.getHostUid();
            }
        }
    }

    // DevxyzClone 1.2.0 (ZiTanIOI ed61551): replace every int arg equal to the
    // virtual uid with the host uid. Newer interfaces such as
    // checkPermissionForDevice(permission, pid, uid, deviceId) end with a
    // deviceId, not a uid, so replaceLastUid must not be used there; matching
    // by value is safe (deviceIds are small, virtual uids are app-range).
    public static void replaceAppUid(Object[] args) {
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

    // DevxyzClone 1.2.0 (ZiTanIOI ed61551): Android 14+ binder PM flags arrive
    // as Long; Number-safe conversion instead of (int) casts.
    public static int toIntValue(Object arg) {
        return arg instanceof Number ? ((Number) arg).intValue() : 0;
    }

    public static int getFirstNumberValue(Object[] args) {
        if (args == null) {
            return 0;
        }
        for (Object arg : args) {
            if (arg instanceof Number) {
                return ((Number) arg).intValue();
            }
        }
        return 0;
    }

    public static String replaceLastAppPkg(Object[] args) {
        int index = BzArrayUtils.indexOfLast(args, String.class);
        if (index != -1) {
            String pkg = (String) args[index];
            if (BlackBoxCore.get().isInstalled(pkg, BlackBoxCore.getUserId())) {
                args[index] = BlackBoxCore.getHostPkg();
            }
            return pkg;
        }
        return null;
    }

    public static String replaceSequenceAppPkg(Object[] args, int sequence) {
        int index = BzArrayUtils.indexOf(args, String.class, sequence);
        if (index != -1) {
            String pkg = (String) args[index];
            if (BlackBoxCore.get().isInstalled(pkg, BlackBoxCore.getUserId())) {
                args[index] = BlackBoxCore.getHostPkg();
            }
            return pkg;
        }
        return null;
    }

    public static int getParamsIndex(Class[] args, Class<?> type) {
        for (int i = 0; i < args.length; i++) {
            Class obj = args[i];
            if (obj.equals(type)) {
                return i;
            }
        }
        return -1;
    }

    public static int getIndex(Object[] args, Class<?> type) {
        return getIndex(args, type, 0);
    }

    public static int getIndex(Object[] args, Class<?> type, int start) {
        for (int i = start; i < args.length; i++) {
            Object obj = args[i];
            if (obj != null && obj.getClass() == type) {
                return i;
            }
            if (type.isInstance(obj)) {
                return i;
            }
        }
        return -1;
    }

    public static Class<?>[] getAllInterface(Class clazz) {
        HashSet<Class<?>> classes = new HashSet<>();
        getAllInterfaces(clazz, classes);
        Class<?>[] result = new Class[classes.size()];
        classes.toArray(result);
        return result;
    }


    public static void getAllInterfaces(Class clazz, HashSet<Class<?>> interfaceCollection) {
        Class<?>[] classes = clazz.getInterfaces();
        if (classes.length != 0) {
            interfaceCollection.addAll(Arrays.asList(classes));
        }
        if (clazz.getSuperclass() != Object.class) {
            getAllInterfaces(clazz.getSuperclass(), interfaceCollection);
        }
    }

    public static int toInt(Object obj){
        // DevxyzClone 1.2.0: Number-safe (was Long-or-cast; null/other Numbers threw).
        return obj instanceof Number ? ((Number) obj).intValue() : 0;
    }

    public static void replaceUserIdIfNeeded(Object[] args, int index) {
        if (args == null || index < 0 || index >= args.length) {
            return;
        }
        if (args[index] instanceof Integer) {
            int userId = (Integer) args[index];
            int hostUserId = BlackBoxCore.getHostUserId();
            if (userId == 0 && hostUserId != 0) {
                args[index] = hostUserId;
            }
        }
    }
}
