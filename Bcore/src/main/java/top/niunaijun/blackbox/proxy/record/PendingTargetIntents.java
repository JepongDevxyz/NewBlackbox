package top.niunaijun.blackbox.proxy.record;

import android.content.Intent;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.utils.DiagLog;
import top.niunaijun.blackbox.utils.Slog;

/**
 * Stash for guest Activity target Intents.
 * DevxyzClone 1.2.0 port of ZiTanIOI/BlackBox 5e3fe85 (10 Sep 2026),
 * delivery mechanism only — host pass-through deliberately NOT ported
 * (identity-verifying SSO such as Katana must stay inside the container).
 *
 * <p>Launching a guest Activity means carrying the guest's own Intent from
 * the initiating process to the process that instantiates the Activity. The
 * old design stuffed it as a Parcelable extra ({@code _B_|_target_}) into the
 * proxy Intent, which must transit system_server. Some ROMs (HyperOS
 * "IntentRedirect Hardening"; Android 16 intent-redirection hardening is the
 * platform version of the same pressure) recursively unpack nested extras;
 * system_server has none of the guest APK's classes, so guest Parcelables
 * unmarshal to null and the target Activity receives a mutilated Intent
 * (BadParcelableException / ClassNotFoundException when unmarshalling).</p>
 *
 * <p>Here the proxy Intent carries only a String token; the Intent body is
 * stashed server-side and fetched by the target process over the container's
 * own binder, so no guest class ever transits system_server and extras stay
 * a raw bundle until they are back in a guest process with a class loader.
 * Stash failure falls back to the old Parcelable extra (see
 * {@link ProxyActivityRecord#saveStub}).</p>
 */
public final class PendingTargetIntents {
    private static final String TAG = "PendingTargetIntents";

    /** Entry lifetime; the normal chain retrieves within milliseconds. */
    private static final long TTL_MS = 60_000L;
    private static final int MAX_ENTRIES = 64;

    private static final Map<String, Entry> sPending = new HashMap<>();

    private PendingTargetIntents() {
    }

    private static final class Entry {
        final Intent intent;
        final long time;

        Entry(Intent intent) {
            this.intent = intent;
            this.time = System.currentTimeMillis();
        }
    }

    // ---------------- server side (:black process) ----------------

    public static String putLocal(Intent intent) {
        if (intent == null) {
            return null;
        }
        String token = UUID.randomUUID().toString();
        synchronized (sPending) {
            trimLocked();
            sPending.put(token, new Entry(intent));
        }
        return token;
    }

    public static Intent getLocal(String token) {
        if (token == null) {
            return null;
        }
        synchronized (sPending) {
            Entry entry = sPending.get(token);
            if (entry == null) {
                return null;
            }
            if (System.currentTimeMillis() - entry.time > TTL_MS) {
                sPending.remove(token);
                return null;
            }
            // Non-destructive: one launch may be queried from several places
            // (HCallbackProxy, ProxyActivity).
            return entry.intent;
        }
    }

    private static void trimLocked() {
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<String, Entry>> it = sPending.entrySet().iterator();
        while (it.hasNext()) {
            if (now - it.next().getValue().time > TTL_MS) {
                it.remove();
            }
        }
        while (sPending.size() >= MAX_ENTRIES) {
            Iterator<Map.Entry<String, Entry>> oldest = sPending.entrySet().iterator();
            if (!oldest.hasNext()) {
                break;
            }
            oldest.next();
            oldest.remove();
        }
    }

    // ---------------- client side (any process) ----------------

    /**
     * Stash the Intent, return its token. Server process writes the local
     * map directly; other processes go over the container binder. Returns
     * null on failure — caller falls back to the Parcelable extra.
     */
    public static String stash(Intent intent) {
        if (intent == null) {
            return null;
        }
        if (isServerSide()) {
            return putLocal(intent);
        }
        try {
            return BlackBoxCore.getBActivityManager().putPendingTargetIntent(intent);
        } catch (Throwable e) {
            Slog.d(TAG, "stash failed: " + e);
            DiagLog.log("pendingTarget stash FAILED " + e);
            return null;
        }
    }

    /** Retrieve by token; null if absent/expired (caller falls back). */
    public static Intent retrieve(String token) {
        if (token == null) {
            return null;
        }
        if (isServerSide()) {
            return getLocal(token);
        }
        try {
            return BlackBoxCore.getBActivityManager().getPendingTargetIntent(token);
        } catch (Throwable e) {
            Slog.d(TAG, "retrieve failed: " + e);
            DiagLog.log("pendingTarget retrieve FAILED " + e);
            return null;
        }
    }

    private static boolean isServerSide() {
        try {
            return BlackBoxCore.get().isServerProcess();
        } catch (Throwable t) {
            return false;
        }
    }
}
