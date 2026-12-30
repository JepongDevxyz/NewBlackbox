package top.niunaijun.blackbox.utils;

import android.content.ComponentName;
import android.content.Intent;
import android.os.Process;

import top.niunaijun.blackbox.app.BActivityThread;

/**
 * WebView renderer-process slot allocation.
 * DevxyzClone 1.2.0 port of ZiTanIOI/BlackBox e19bfe6 (10 Sep 2026).
 *
 * <p>The WebView provider declares a pool of renderer services
 * {@code org.chromium.content.app.SandboxedProcessService0 .. N} (~40), and
 * Chromium's ConnectionAllocator picks a free index inside its own process,
 * always starting at 0. Multiple guest processes (each a separate host child
 * process) therefore all bind {@code SandboxedProcessService0}; the renderer's
 * ChildProcessService serves one client only, so the second guest needing a
 * WebView never gets a renderer ("Service is already bound by pid A, cannot
 * bind for pid B") and its WebView white-screens or instantly exits — exactly
 * the in-game account/WebView surfaces. Here the bindService hook offsets the
 * service index per guest process so each guest owns a slot range.</p>
 */
public final class WebViewRendererSlots {
    private static final String TAG = "WebViewRendererSlots";

    private static final String SERVICE_PREFIX = "org.chromium.content.app.SandboxedProcessService";

    /** Services declared by the provider (conservative 40, as measured upstream). */
    private static final int POOL_SIZE = 40;
    /** Slots reserved per guest process. 40 / 4 = up to 10 guest processes. */
    private static final int SLOTS_PER_PROCESS = 4;

    private WebViewRendererSlots() {
    }

    /**
     * If the component is a WebView renderer service, return it with the index
     * reallocated for the current guest process; otherwise return null
     * (no change needed).
     */
    public static ComponentName remapComponent(ComponentName componentName) {
        if (componentName == null) {
            return null;
        }
        String className = componentName.getClassName();
        if (className == null || !className.startsWith(SERVICE_PREFIX)) {
            return null;
        }
        int index;
        try {
            index = Integer.parseInt(className.substring(SERVICE_PREFIX.length()));
        } catch (Throwable t) {
            return null;
        }
        if (index < 0 || index >= POOL_SIZE) {
            return null;
        }
        // 1.3.4 collision fix: Chromium's allocator may hand this process
        // any index in the pool (not just 0..3), so fold it into this
        // guest's reserved range with index % SLOTS_PER_PROCESS. The old
        // slot*4 + index mapped e.g. slot 1 / index 4 to 8, which is slot
        // 2's first service - two guests could bind the same renderer.
        int mapped = slotForCurrentProcess() * SLOTS_PER_PROCESS
                + (index % SLOTS_PER_PROCESS);
        if (mapped < 0 || mapped >= POOL_SIZE || mapped == index) {
            return null;
        }
        Slog.d(TAG, "remap webview renderer service " + index + " -> " + mapped
                + " (pid " + Process.myPid() + ")");
        DiagLog.log("webviewRenderer remap " + index + "->" + mapped
                + " pid=" + Process.myPid());
        return new ComponentName(componentName.getPackageName(), SERVICE_PREFIX + mapped);
    }

    /**
     * Rewrite the bind target if needed. Returns a NEW Intent (component
     * rewritten) for the caller to substitute into the args, or null when no
     * rewrite applies. Must be a copy: Chromium retries renderer startup with
     * the same Intent object, and in-place rewriting would drift the index
     * 0 -> 4 -> 8 -> 12 across retries.
     */
    public static Intent remapIntent(Intent intent) {
        if (intent == null) {
            return null;
        }
        try {
            ComponentName mapped = remapComponent(intent.getComponent());
            if (mapped == null) {
                return null;
            }
            Intent copy = new Intent(intent);
            copy.setComponent(mapped);
            return copy;
        } catch (Throwable t) {
            Slog.d(TAG, "remapIntent failed: " + t);
            return null;
        }
    }

    private static int slotForCurrentProcess() {
        // Framework classes exist per guest process and statics are not shared,
        // so a local counter would start at 0 in every process. Use the guest
        // process number (bpid) allocated centrally by the container server,
        // which is unique across processes.
        try {
            int bpid = BActivityThread.getAppPid();
            if (bpid >= 0) {
                return bpid % (POOL_SIZE / SLOTS_PER_PROCESS);
            }
        } catch (Throwable ignored) {
        }
        // Fallback before bpid init: pid modulo, at least not all-zero.
        return Process.myPid() % (POOL_SIZE / SLOTS_PER_PROCESS);
    }
}
