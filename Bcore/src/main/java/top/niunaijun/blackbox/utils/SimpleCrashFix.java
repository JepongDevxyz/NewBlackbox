package top.niunaijun.blackbox.utils;

import android.os.Process;
import android.util.Log;

import top.niunaijun.blackbox.BlackBoxCore;


/**
 * DevxyzClone 1.3.4 (crash consolidation): this handler used to SWALLOW
 * whole crash categories (null-context, GMS, WebView, AttributionSource,
 * social-media) by returning from uncaughtException without delegating.
 * The thread died silently, the process limped on in a half-dead state,
 * and the only trace was a one-line sendLogs caption with no stack - so
 * a login/switch crash inside a clone was invisible. Now every category
 * is DiagLogged with the FULL stack under CRASH-SWALLOWED-REMOVED and
 * then delegated to the previous handler exactly like a fatal crash.
 * Nothing is swallowed anymore; sendLogs is no longer used here.
 */
public class SimpleCrashFix {
    private static final String TAG = "SimpleCrashFix";
    private static boolean sIsInstalled = false;
    private static volatile Thread.UncaughtExceptionHandler sInstalledHandler;
    // Re-entry guard: if logging/delegating somehow re-enters this handler
    // on the same thread, delegate directly instead of recursing.
    private static final ThreadLocal<Boolean> sHandling = new ThreadLocal<>();

    public static void installSimpleFix() {
        if (sIsInstalled) {
            Slog.d(TAG, "Simple crash fix already installed");
            return;
        }

        try {
            Slog.d(TAG, "Installing essential crash fix...");


            installGlobalExceptionHandler();


            installContextWrapperHook();

            sIsInstalled = true;
            Slog.d(TAG, "Essential crash fix installed successfully");
        } catch (Exception e) {
            Slog.e(TAG, "Failed to install essential crash fix: " + e.getMessage(), e);
        }
    }


    private static void installGlobalExceptionHandler() {
        try {

            final Thread.UncaughtExceptionHandler currentHandler =
                    Thread.getDefaultUncaughtExceptionHandler();
            if (currentHandler != null && currentHandler == sInstalledHandler) {
                Slog.d(TAG, "Global exception handler already ours, not re-wrapping");
                return;
            }

            Thread.UncaughtExceptionHandler handler = new Thread.UncaughtExceptionHandler() {
                @Override
                public void uncaughtException(Thread thread, Throwable throwable) {
                    if (Boolean.TRUE.equals(sHandling.get())) {
                        delegate(currentHandler, thread, throwable);
                        return;
                    }
                    sHandling.set(Boolean.TRUE);
                    try {
                        String category = crashCategory(throwable);
                        // 1.3.4: full stack to DiagLog, then delegate.
                        // The old per-category `return` swallow is gone.
                        DiagLog.log("CRASH-SWALLOWED-REMOVED category=" + category
                                + " pkg=" + safeAppPackage()
                                + " process=" + safeProcessName()
                                + " pid=" + Process.myPid()
                                + " thread=" + (thread != null ? thread.getName() : "null")
                                + "\n" + Log.getStackTraceString(throwable));
                        Slog.e(TAG, "Uncaught crash category=" + category
                                + ", logged to DiagLog, delegating", throwable);
                    } catch (Throwable t) {
                        Slog.e(TAG, "Failed to DiagLog crash: " + t.getMessage());
                    } finally {
                        sHandling.remove();
                    }
                    delegate(currentHandler, thread, throwable);
                }
            };
            sInstalledHandler = handler;
            Thread.setDefaultUncaughtExceptionHandler(handler);

            Slog.d(TAG, "Global exception handler installed successfully");
        } catch (Exception e) {
            Slog.e(TAG, "Failed to install global exception handler: " + e.getMessage(), e);
        }
    }

    private static void delegate(Thread.UncaughtExceptionHandler previous,
                                 Thread thread, Throwable throwable) {
        if (previous != null && previous != sInstalledHandler) {
            previous.uncaughtException(thread, throwable);
        } else {
            // No previous handler: never swallow a fatal crash into a
            // zombie process - reproduce the runtime's kill behaviour.
            DiagLog.log("CRASH-SWALLOWED-REMOVED no previous handler, killing process pid="
                    + Process.myPid());
            Process.killProcess(Process.myPid());
            System.exit(10);
        }
    }

    private static String crashCategory(Throwable throwable) {
        if (isNullContextCrash(throwable)) {
            return "NullContext";
        }
        if (isGooglePlayServicesCrash(throwable)) {
            return "GMS";
        }
        if (isWebViewCrash(throwable)) {
            return "WebView";
        }
        if (isAttributionSourceCrash(throwable)) {
            return "Attribution";
        }
        if (isSocialMediaAppCrash(throwable)) {
            return "SocialMedia";
        }
        return "Fatal";
    }

    private static String safeAppPackage() {
        try {
            String pkg = BlackBoxCore.getAppPackageName();
            return pkg != null ? pkg : BlackBoxCore.getHostPkg();
        } catch (Throwable t) {
            return "unknown";
        }
    }

    private static String safeProcessName() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                String name = android.app.Application.getProcessName();
                if (name != null) {
                    return name;
                }
            }
        } catch (Throwable ignored) {
        }
        return "pid" + Process.myPid();
    }


    private static void installContextWrapperHook() {
        try {
            
            ContextWrapperHook.installHook();
            Slog.d(TAG, "Context wrapper hook installed");
        } catch (Exception e) {
            Slog.e(TAG, "Failed to install context wrapper hook: " + e.getMessage(), e);
        }
    }
    
    
    private static boolean isNullContextCrash(Throwable throwable) {
        if (throwable == null) {
            return false;
        }
        
        String message = throwable.getMessage();
        if (message != null) {
            return message.contains("Context") || 
                   message.contains("context") ||
                   message.contains("getResources") ||
                   message.contains("getPackageManager") ||
                   message.contains("getClassLoader");
        }
        
        
        StackTraceElement[] stackTrace = throwable.getStackTrace();
        if (stackTrace != null) {
            for (StackTraceElement element : stackTrace) {
                String className = element.getClassName();
                String methodName = element.getMethodName();
                
                if (className.contains("Context") || 
                    className.contains("ContextWrapper") ||
                    methodName.contains("getResources") ||
                    methodName.contains("getPackageManager") ||
                    methodName.contains("getClassLoader")) {
                    return true;
                }
            }
        }
        
        return false;
    }
    
    
    private static boolean isGooglePlayServicesCrash(Throwable throwable) {
        if (throwable == null) {
            return false;
        }
        
        String message = throwable.getMessage();
        if (message != null) {
            return message.contains("Google Play Services") ||
                   message.contains("GooglePlayServicesUtil") ||
                   message.contains("GoogleApiAvailability") ||
                   message.contains("com.google.android.gms");
        }
        
        
        StackTraceElement[] stackTrace = throwable.getStackTrace();
        if (stackTrace != null) {
            for (StackTraceElement element : stackTrace) {
                String className = element.getClassName();
                if (className.contains("com.google.android.gms") ||
                    className.contains("GooglePlayServicesUtil") ||
                    className.contains("GoogleApiAvailability")) {
                    return true;
                }
            }
        }
        
        return false;
    }

    
    private static boolean isWebViewCrash(Throwable throwable) {
        if (throwable == null) {
            return false;
        }
        
        String message = throwable.getMessage();
        if (message != null) {
            return message.contains("WebView") ||
                   message.contains("webview") ||
                   message.contains("WebViewDatabase") ||
                   message.contains("WebSettings") ||
                   message.contains("data directory");
        }
        
        
        StackTraceElement[] stackTrace = throwable.getStackTrace();
        if (stackTrace != null) {
            for (StackTraceElement element : stackTrace) {
                String className = element.getClassName();
                String methodName = element.getMethodName();
                if (className.contains("WebView") ||
                    className.contains("WebViewDatabase") ||
                    className.contains("WebSettings") ||
                    methodName.contains("webView") ||
                    methodName.contains("WebView")) {
                    return true;
                }
            }
        }
        
        return false;
    }

    
    private static boolean isAttributionSourceCrash(Throwable throwable) {
        if (throwable == null) {
            return false;
        }
        
        String message = throwable.getMessage();
        if (message != null) {
            return message.contains("AttributionSource") ||
                   message.contains("attribution") ||
                   message.contains("Calling uid") ||
                   message.contains("source uid") ||
                   message.contains("UID mismatch");
        }
        
        
        StackTraceElement[] stackTrace = throwable.getStackTrace();
        if (stackTrace != null) {
            for (StackTraceElement element : stackTrace) {
                String className = element.getClassName();
                String methodName = element.getMethodName();
                if (className.contains("AttributionSource") ||
                    className.contains("ContentProvider") ||
                    methodName.contains("enforceCallingUid") ||
                    methodName.contains("enforceCallingUidAndPid")) {
                    return true;
                }
            }
        }
        
        return false;
    }

    
    private static boolean isSocialMediaAppCrash(Throwable throwable) {
        if (throwable == null) {
            return false;
        }
        
        String message = throwable.getMessage();
        if (message != null) {
            return message.contains("Facebook") ||
                   message.contains("Instagram") ||
                   message.contains("WhatsApp") ||
                   message.contains("Telegram") ||
                   message.contains("Twitter") ||
                   message.contains("TikTok") ||
                   message.contains("Snapchat") ||
                   message.contains("YouTube") ||
                   message.contains("LinkedIn");
        }
        
        
        StackTraceElement[] stackTrace = throwable.getStackTrace();
        if (stackTrace != null) {
            for (StackTraceElement element : stackTrace) {
                String className = element.getClassName();
                if (className.contains("com.facebook") ||
                    className.contains("com.instagram") ||
                    className.contains("com.whatsapp") ||
                    className.contains("org.telegram") ||
                    className.contains("com.twitter") ||
                    className.contains("com.zhiliaoapp.musically") ||
                    className.contains("com.snapchat") ||
                    className.contains("com.google.android.youtube") ||
                    className.contains("com.linkedin")) {
                    return true;
                }
            }
        }
        
        return false;
    }
}
