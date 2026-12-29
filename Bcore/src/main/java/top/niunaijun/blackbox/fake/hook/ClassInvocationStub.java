package top.niunaijun.blackbox.fake.hook;

import android.text.TextUtils;
import android.util.Log;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

import java.lang.reflect.InvocationTargetException;

import top.niunaijun.blackbox.utils.DiagLog;
import top.niunaijun.blackbox.utils.MethodParameterUtils;


public abstract class ClassInvocationStub implements InvocationHandler, IInjectHook {
    public static final String TAG = ClassInvocationStub.class.getSimpleName();

    private final Map<String, MethodHook> mMethodHookMap = new HashMap<>();
    private Object mBase;
    private Object mProxyInvocation;
    private boolean onlyProxy;
    private boolean mInstalled;

    /** True only after injectHook() bound a real target. A registered proxy
     *  that never installs must be visible, never silently inert (1.3.1). */
    public boolean isInstalled() {
        return mInstalled;
    }

    protected abstract Object getWho();

    protected abstract void inject(Object baseInvocation, Object proxyInvocation);

    protected void onBindMethod() {

    }

    protected Object getProxyInvocation() {
        return mProxyInvocation;
    }

    protected Object getBase() {
        return mBase;
    }

    protected void onlyProxy(boolean o) {
        onlyProxy = o;
    }

    @Override
    public void injectHook() {
        String name = getClass().getSimpleName();
        try {
            mBase = getWho();
        } catch (Throwable t) {
            mInstalled = false;
            DiagLog.log("hook-install FAIL " + name + " getWho threw " + t);
            return;
        }
        if (mBase == null) {
            // 1.3.1: this used to return silently, leaving 27 registered
            // proxies inert with no trace. Log loudly; HookManager summary
            // counts it as not installed.
            mInstalled = false;
            DiagLog.log("hook-install FAIL " + name + " getWho=null (no target)");
            return;
        }
        try {
            mProxyInvocation = Proxy.newProxyInstance(mBase.getClass().getClassLoader(), MethodParameterUtils.getAllInterface(mBase.getClass()), this);
        } catch (Throwable t) {
            mInstalled = false;
            DiagLog.log("hook-install FAIL " + name + " proxy-create threw " + t);
            return;
        }
        // DevxyzClone 1.3.2 (poison-proxy): inject() may PARTIALLY succeed
        // - e.g. replaceSystemService done, then a later reflective set
        // throws. The proxy is then LIVE in the guest but, in the old
        // code, the exception skipped onBindMethod/annotation scan, so it
        // served every call hook-less (identity/permission answers wrong
        // with no trace). Binding now runs in finally, unconditionally.
        boolean injectFailed = false;
        try {
            if (!onlyProxy) {
                inject(mBase, mProxyInvocation);
            }
        } catch (Throwable t) {
            injectFailed = true;
            DiagLog.log("hook-install PARTIAL " + name + " inject threw " + t
                    + " - binding hooks anyway (proxy may already be live)");
        } finally {
            try {
                onBindMethod();
            } catch (Throwable t) {
                DiagLog.log("hook-install FAIL " + name + " onBindMethod threw " + t);
            }
            Class<?>[] declaredClasses = this.getClass().getDeclaredClasses();
            for (Class<?> declaredClass : declaredClasses) {
                initAnnotation(declaredClass);
            }
            ScanClass scanClass = this.getClass().getAnnotation(ScanClass.class);
            if (scanClass != null) {
                for (Class<?> aClass : scanClass.value()) {
                    for (Class<?> declaredClass : aClass.getDeclaredClasses()) {
                        initAnnotation(declaredClass);
                    }
                }
            }
        }
        mInstalled = true;
        DiagLog.log("hook-install " + (injectFailed ? "PARTIAL" : "OK") + " " + name
                + " hooks=" + mMethodHookMap.size());
    }

    protected void initAnnotation(Class<?> clazz) {
        ProxyMethod proxyMethod = clazz.getAnnotation(ProxyMethod.class);
        if (proxyMethod != null) {
            final String name = proxyMethod.value();
            if (!TextUtils.isEmpty(name)) {
                try {
                    addMethodHook(name, (MethodHook) clazz.newInstance());
                } catch (Throwable t) {
                    t.printStackTrace();
                }
            }
        }
        ProxyMethods proxyMethods = clazz.getAnnotation(ProxyMethods.class);
        if (proxyMethods != null) {
            String[] value = proxyMethods.value();
            for (String name : value) {
                try {
                    addMethodHook(name, (MethodHook) clazz.newInstance());
                } catch (Throwable t) {
                    t.printStackTrace();
                }
            }
        }
    }

    protected void addMethodHook(MethodHook methodHook) {
        mMethodHookMap.put(methodHook.getMethodName(), methodHook);
    }

    protected void addMethodHook(String name, MethodHook methodHook) {
        mMethodHookMap.put(name, methodHook);
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        MethodHook methodHook = mMethodHookMap.get(method.getName());
        if (methodHook == null || !methodHook.isEnable()) {
            return invokeBase(method, args);
        }
        try {
            Object result = methodHook.beforeHook(mBase, method, args);
            if (result != null) {
                return result;
            }
            result = methodHook.hook(mBase, method, args);
            return methodHook.afterHook(result);
        } catch (InvocationTargetException e) {
            // Unwrap so guests catching by exception type (SecurityException,
            // RemoteException, ...) see the real exception, not the wrapper.
            throw unwrap(e);
        } catch (Throwable t) {
            // A broken hook must not crash the guest: log the real cause and
            // fall back to the unhooked base call (1.3.1).
            DiagLog.log("hook-invoke FAIL " + getClass().getSimpleName() + "." + method.getName()
                    + " " + t + " -> base fallback");
            return invokeBase(method, args);
        }
    }

    private Object invokeBase(Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(mBase, args);
        } catch (InvocationTargetException e) {
            throw unwrap(e);
        }
    }

    private static Throwable unwrap(InvocationTargetException e) {
        Throwable cause = e.getCause();
        // getCause() can be null; throwing it NPE'd and masked the real error.
        return cause != null ? cause : e;
    }
}
