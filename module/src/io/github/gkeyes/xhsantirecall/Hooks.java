package io.github.gkeyes.xhsantirecall;

import android.util.Log;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

import java.lang.reflect.Method;
import java.util.List;

/**
 * Hooks the Room persistence layer instead of Xiaohongshu's own classes: a recall is applied by
 * updating the whole {@code MessageBean} (revoked=true, content replaced by the hint). Catching
 * it at {@code EntityDeletionOrUpdateAdapter} means no obfuscated method name is involved, and
 * the original text can be written back before the row hits SQLite.
 */
final class Hooks {

    static final String TAG = Msg.TAG;
    private static volatile boolean sInstalled;

    private Hooks() {
    }

    static void install(XposedModule api, ClassLoader cl) {
        if (sInstalled) return;
        sInstalled = true;
        try {
            Msg.init(cl);
        } catch (Throwable t) {
            Log.e(TAG, "MessageBean lookup failed", t);
            return;
        }
        if (!Msg.ready()) {
            Log.e(TAG, "MessageBean fields missing; hooks skipped");
            return;
        }
        int inserts = hook(api, cl, "androidx.room.EntityInsertionAdapter", true);
        int updates = hook(api, cl, "androidx.room.EntityDeletionOrUpdateAdapter", false);
        int dao = traceDao(api, cl);
        Log.i(TAG, "installed: insert-hooks=" + inserts + " update-hooks=" + updates
                + " dao-trace=" + dao);
    }

    private static int hook(XposedModule api, ClassLoader cl, String className, boolean remember) {
        Class<?> cls;
        try {
            cls = Class.forName(className, false, cl);
        } catch (Throwable t) {
            Log.w(TAG, "missing " + className);
            return 0;
        }
        int n = 0;
        for (Method m : cls.getDeclaredMethods()) {
            Class<?>[] ps = m.getParameterTypes();
            if (ps.length != 1) continue;
            if (ps[0] != Object.class && !Iterable.class.isAssignableFrom(ps[0])) continue;
            try {
                api.hook(m)
                        .setPriority(XposedInterface.PRIORITY_HIGHEST)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .setId("xhs-antirecall." + (remember ? "insert." : "update.") + m.getName())
                        .intercept(chain -> {
                            try {
                                handle(chain.getArg(0), remember);
                            } catch (Throwable t) {
                                Log.w(TAG, "adapter hook error", t);
                            }
                            return chain.proceed();
                        });
                n++;
            } catch (Throwable t) {
                Log.w(TAG, "hook failed: " + m, t);
            }
        }
        return n;
    }

    /** Temporary: log every DAO entry so one recall shows which statement is used. */
    private static int traceDao(XposedModule api, ClassLoader cl) {
        Class<?> dao;
        try {
            dao = Class.forName("com.xingin.chatbase.db.dao.h", false, cl);
        } catch (Throwable t) {
            Log.w(TAG, "dao class not found");
            return 0;
        }
        int n = 0;
        for (Method m : dao.getDeclaredMethods()) {
            if (m.getName().startsWith("<")) continue;
            final String tag = m.getName() + "/" + m.getParameterCount();
            try {
                api.hook(m)
                        .setPriority(XposedInterface.PRIORITY_LOWEST)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .setId("xhs-antirecall.dao." + tag)
                        .intercept(chain -> {
                            Log.i(TAG, "DAO " + tag);
                            return chain.proceed();
                        });
                n++;
            } catch (Throwable ignored) {
            }
        }
        return n;
    }

    private static void handle(Object arg, boolean remember) {
        if (arg instanceof Iterable<?> it) {
            for (Object o : it) {
                one(o, remember);
            }
            return;
        }
        one(arg, remember);
    }

    private static int sSeen;

    private static void one(Object bean, boolean remember) {
        if (!Msg.isBean(bean)) return;
        if (sSeen < 40) {
            sSeen++;
            Log.i(TAG, (remember ? "bean.insert " : "bean.update ") + dump(bean));
        }
        // Both paths are tried for repair: a chat re-open re-syncs from the server and writes
        // the recalled row back through the INSERT (REPLACE) path, not only through update.
        if (Msg.repair(bean)) return;
        if (remember) Msg.remember(bean);
    }

    /** Diagnostic helper kept for the first test round. */
    static String dump(Object bean) {
        return "key=" + Msg.key(bean) + " content=" + Msg.content(bean);
    }

    static List<String> none() {
        return List.of();
    }
}
