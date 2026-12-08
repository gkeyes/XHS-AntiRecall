package io.github.gkeyes.xhsantirecall;

import android.util.Log;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * MessageBean access by field name. Unlike WeChat, Xiaohongshu's chat model is not obfuscated:
 * {@code content}, {@code revoked}, {@code uuid} and {@code id} keep their names, so plain
 * reflection is enough and survives version bumps far better than hard-coded method names.
 */
final class Msg {

    static final String TAG = "XhsAntiRecall";

    private static volatile Class<?> sBean;
    private static Field fContent;
    private static Field fRevoked;
    private static Field fUuid;
    private static Field fId;
    private static Field fSenderId;

    /** uuid/id -> original text, so a revoke overwrite can be undone. */
    private static final Map<String, String> CONTENT = new ConcurrentHashMap<>();

    private Msg() {
    }

    static void init(ClassLoader cl) throws Throwable {
        sBean = Class.forName("com.xingin.chatbase.bean.MessageBean", false, cl);
        fContent = find(sBean, "content");
        fRevoked = find(sBean, "revoked");
        fUuid = find(sBean, "uuid");
        fId = find(sBean, "id");
        fSenderId = find(sBean, "senderId");
    }

    static boolean ready() {
        return sBean != null && fContent != null && fRevoked != null;
    }

    static boolean isBean(Object o) {
        return o != null && sBean != null && sBean.isInstance(o);
    }

    static String key(Object bean) {
        String v = str(fUuid, bean);
        if (v == null || v.isEmpty()) v = str(fId, bean);
        return v == null ? "" : v;
    }

    static String content(Object bean) {
        return str(fContent, bean);
    }

    static boolean revoked(Object bean) {
        try {
            return fRevoked != null && fRevoked.getBoolean(bean);
        } catch (Throwable t) {
            return false;
        }
    }

    static void setRevoked(Object bean, boolean value) {
        try {
            if (fRevoked != null) fRevoked.setBoolean(bean, value);
        } catch (Throwable ignored) {
        }
    }

    static void setContent(Object bean, String value) {
        try {
            if (fContent != null) fContent.set(bean, value);
        } catch (Throwable ignored) {
        }
    }

    static void remember(Object bean) {
        String k = key(bean);
        String c = content(bean);
        if (k.isEmpty() || c == null) return;
        if (CONTENT.size() > 4000) CONTENT.clear();
        CONTENT.put(k, c);
    }

    /** Restores a revoked overwrite. Returns true when something was repaired. */
    static boolean repair(Object bean) {
        if (!isBean(bean) || !revoked(bean)) return false;
        String k = key(bean);
        String original = k.isEmpty() ? null : CONTENT.get(k);
        if (original == null) {
            Log.i(TAG, "revoke seen but no cached copy key=" + k);
            return false;
        }
        setContent(bean, original);
        setRevoked(bean, false);
        Log.i(TAG, "revoke undone key=" + k + " restored=" + original.length());
        return true;
    }

    private static String str(Field f, Object o) {
        try {
            Object v = f == null ? null : f.get(o);
            return v instanceof String ? (String) v : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Field find(Class<?> cls, String name) {
        Class<?> cur = cls;
        while (cur != null && cur != Object.class) {
            try {
                Field f = cur.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException e) {
                cur = cur.getSuperclass();
            }
        }
        return null;
    }
}
