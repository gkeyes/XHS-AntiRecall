package io.github.gkeyes.xhsantirecall;

import android.app.Application;
import android.content.Context;
import android.util.Log;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

import java.lang.reflect.Method;

/**
 * LSPosed entry (libxposed API 102).
 *
 * <p>Hooks are installed after {@code Application#onCreate}, using the application's live
 * ClassLoader — the same lesson learned on WeChat: resolving classes too early (in attach) can
 * bind to a stale copy and every hook silently misses.
 */
public final class ModuleMain extends XposedModule {

    private static final String TAG = Hooks.TAG;
    private static final String TARGET = "com.xingin.xhs";

    private volatile boolean mMainProcess;
    private volatile ClassLoader mCl;
    private volatile boolean mInstalled;

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        String proc = param.getProcessName();
        mMainProcess = !param.isSystemServer()
                && (proc == null || proc.isEmpty() || TARGET.equals(proc));
        Log.i(TAG, "loaded process=" + proc + " main=" + mMainProcess
                + " framework=" + safeFramework() + " api=" + safeApi());
        if (!mMainProcess) {
            try {
                detach();
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public void onPackageLoaded(PackageLoadedParam param) {
        if (!mMainProcess || mInstalled) return;
        if (!TARGET.equals(param.getPackageName())) return;
        mCl = param.getDefaultClassLoader();
        mInstalled = true;
        hookApplication();
    }

    private void hookApplication() {
        try {
            Method onCreate = Application.class.getDeclaredMethod("onCreate");
            hook(onCreate)
                    .setPriority(XposedInterface.PRIORITY_HIGHEST)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("xhs-antirecall.app-oncreate")
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        try {
                            Object app = chain.getThisObject();
                            ClassLoader live = app instanceof Context
                                    ? ((Context) app).getClassLoader() : mCl;
                            if (live != null) mCl = live;
                            Log.i(TAG, "post-create install with loader=" + live);
                            Hooks.install(this, mCl);
                        } catch (Throwable t) {
                            Log.e(TAG, "install failed", t);
                        }
                        return result;
                    });
        } catch (Throwable t) {
            Log.e(TAG, "onCreate hook failed", t);
        }
    }

    private String safeFramework() {
        try {
            return getFrameworkName() + " " + getFrameworkVersion();
        } catch (Throwable t) {
            return "?";
        }
    }

    private int safeApi() {
        try {
            return getApiVersion();
        } catch (Throwable t) {
            return -1;
        }
    }
}
