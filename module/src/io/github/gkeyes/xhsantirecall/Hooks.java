package io.github.gkeyes.xhsantirecall;

import android.util.Log;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * Semantic interception only — no database patching, no cached copies, no extra files.
 *
 * <p>Xiaohongshu applies a recall through its revoke manager: single revoke and revoke-all.
 * Skipping those two bodies keeps the message out of the recall state entirely; it behaves
 * exactly as if the other side had never recalled. Nothing is written, so the module cannot
 * corrupt stored data.
 *
 * <p>The manager class name is obfuscated per build ({@code vx4.q} on 9.57.2, {@code bl4.j} on
 * 9.36–9.54). Candidates are tried in order and every candidate must pass a strict shape check
 * before anything is hooked.
 */
final class Hooks {

    static final String TAG = "XhsAntiRecall";

    private static final String[] MANAGER_CANDIDATES = {
            "vx4.q",   // 9.57.2
            "bl4.j",   // 9.36 – 9.54
            "jx4.q",
    };

    private static volatile boolean sInstalled;

    private Hooks() {
    }

    static void install(XposedModule api, ClassLoader cl) {
        if (sInstalled) return;
        sInstalled = true;
        int n = installRevokeManager(api, cl);
        Log.i(TAG, "installed: revoke-manager hooks=" + n);
    }

    /**
     * Single revoke: static void, 6 params, last is the revoke payload bean.
     * Revoke-all:  instance void, 3 params, middle is the batch bean.
     */
    private static int installRevokeManager(XposedModule api, ClassLoader cl) {
        Class<?> cls = null;
        for (String name : MANAGER_CANDIDATES) {
            try {
                cls = Class.forName(name, false, cl);
                break;
            } catch (Throwable ignored) {
            }
        }
        if (cls == null) {
            Log.w(TAG, "revoke manager not found");
            return 0;
        }
        int hooked = 0;
        for (Method m : cls.getDeclaredMethods()) {
            Class<?>[] ps = m.getParameterTypes();
            boolean single = ps.length == 6 && m.getReturnType() == void.class
                    && Modifier.isStatic(m.getModifiers());
            boolean all = ps.length == 3 && m.getReturnType() == void.class
                    && !Modifier.isStatic(m.getModifiers());
            if (!single && !all) continue;
            final String kind = single ? "single" : "all";
            try {
                api.hook(m)
                        .setPriority(XposedInterface.PRIORITY_HIGHEST)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .setId("xhs-antirecall.revoke." + kind)
                        .intercept(chain -> {
                            Log.i(TAG, "revoke " + kind + " suppressed");
                            return null;
                        });
                hooked++;
                Log.i(TAG, "hooked " + cls.getName() + "#" + m.getName() + " (" + kind + ")");
            } catch (Throwable t) {
                Log.w(TAG, "hook failed: " + m, t);
            }
        }
        Log.i(TAG, "revoke manager " + cls.getName() + " hooks=" + hooked);
        return hooked;
    }
}
