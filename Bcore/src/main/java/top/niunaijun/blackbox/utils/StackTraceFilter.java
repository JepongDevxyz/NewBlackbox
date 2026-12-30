package top.niunaijun.blackbox.utils;

/**
 * DevxyzClone 1.3.4 (crash consolidation): pass-through only.
 *
 * <p>This handler used to rewrite the crashing throwable's stack trace,
 * deleting every frame whose class name contained xposed / epic /
 * virtual / blackbox / hook before delegating. That destroyed exactly
 * the evidence needed to diagnose login/switch crashes inside clones
 * (the container frames ARE the story), so the mutation is removed:
 * the throwable now reaches the previous handler byte-for-byte as
 * thrown. The class and its install() entry point stay so existing
 * install sites keep working, and install is idempotent - the static
 * initializer plus BlackBoxCore's explicit install() call used to wrap
 * the chain twice.</p>
 */
public class StackTraceFilter {
    private static volatile Thread.UncaughtExceptionHandler sInstalledHandler;

    static {
        install();
    }

    public static void install() {
        try {
            Thread.UncaughtExceptionHandler current =
                    Thread.getDefaultUncaughtExceptionHandler();
            if (current == null) {
                // No previous handler to delegate to: installing a
                // pass-through here would swallow the crash instead of
                // letting the runtime's default kill behaviour happen.
                return;
            }
            if (current == sInstalledHandler) {
                return;
            }
            final Thread.UncaughtExceptionHandler previousHandler = current;
            Thread.UncaughtExceptionHandler handler = (t, e) -> {
                // 1.3.4: NO stack-trace mutation. Delegate untouched.
                previousHandler.uncaughtException(t, e);
            };
            sInstalledHandler = handler;
            Thread.setDefaultUncaughtExceptionHandler(handler);
        } catch (Throwable ignored) {
        }
    }
}
