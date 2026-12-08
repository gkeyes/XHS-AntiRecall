package io.github.gkeyes.xhsantirecall;

import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Xiaohongshu persists chat messages as a Room entity (obfuscated name, e.g. {@code ky4.m})
 * whose fields keep their original names: {@code content}, {@code uuid}, {@code msgId},
 * {@code storeId}. The entity has NO "revoked" column — a recall overwrites {@code content}
 * with the "消息已撤回" hint. So the module caches the original text per message and writes it
 * back when an overwrite with a recall hint is about to hit SQLite.
 */
final class Msg {

    static final String TAG = "XhsAntiRecall";

    private static volatile Class<?> sEntity;
    private static Field fContent;
    private static Field fUuid;
    private static Field fMsgId;
    private static Field fContentType;

    /** uuid/msgId -> original text. */
    private static final Map<String, String> CONTENT = new ConcurrentHashMap<>();
    /** uuid/msgId -> original content_type (1 = text). A recall flips it to 10. */
    private static final Map<String, Integer> CONTENT_TYPE = new ConcurrentHashMap<>();

    private Msg() {
    }

    static void init(ClassLoader cl) throws Throwable {
        Class<?> dao = Class.forName("com.xingin.chatbase.db.dao.h", false, cl);
        sEntity = findEntity(dao);
        if (sEntity == null) {
            sEntity = Class.forName("ky4.m", false, cl);
        }
        fContent = find(sEntity, "content");
        fUuid = find(sEntity, "uuid");
        fMsgId = find(sEntity, "msgId");
        fContentType = find(sEntity, "contentType");
        Log.i(TAG, "entity=" + sEntity.getName() + " content=" + (fContent != null)
                + " uuid=" + (fUuid != null) + " msgId=" + (fMsgId != null));
    }

    /** The DAO's single-entity methods reveal the Room entity class — no hard-coded name. */
    private static Class<?> findEntity(Class<?> dao) {
        for (Method m : dao.getDeclaredMethods()) {
            Class<?>[] ps = m.getParameterTypes();
            if (ps.length != 1) continue;
            Class<?> p = ps[0];
            if (p == String.class || p.isPrimitive() || Iterable.class.isAssignableFrom(p)) continue;
            try {
                p.getDeclaredField("content");
                p.getDeclaredField("uuid");
                return p;
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    static boolean ready() {
        return sEntity != null && fContent != null;
    }

    static boolean isBean(Object o) {
        return o != null && sEntity != null && sEntity.isInstance(o);
    }

    static String key(Object bean) {
        String v = str(fUuid, bean);
        if (v == null || v.isEmpty()) v = str(fMsgId, bean);
        return v == null ? "" : v;
    }

    static String content(Object bean) {
        return str(fContent, bean);
    }

    static void setContent(Object bean, String value) {
        try {
            if (fContent != null) fContent.set(bean, value);
        } catch (Throwable ignored) {
        }
    }

    /** "消息已撤回" / "此消息已被群主/管理员撤回" / anything carrying the recall wording. */
    static boolean looksLikeRecall(String s) {
        if (s == null || s.isEmpty() || s.length() > 4000) return false;
        return s.contains("撤回") || s.contains("revoked") || s.contains("recalled");
    }

    static int contentType(Object bean) {
        try {
            return fContentType == null ? -1 : fContentType.getInt(bean);
        } catch (Throwable t) {
            return -1;
        }
    }

    static void setContentType(Object bean, int value) {
        try {
            if (fContentType != null) fContentType.setInt(bean, value);
        } catch (Throwable ignored) {
        }
    }

    static void remember(Object bean) {
        String k = key(bean);
        String c = content(bean);
        if (k.isEmpty() || c == null || looksLikeRecall(c)) return;
        if (CONTENT.size() > 5000) {
            CONTENT.clear();
            CONTENT_TYPE.clear();
        }
        CONTENT.put(k, c);
        CONTENT_TYPE.put(k, contentType(bean));
    }

    /** Rewrites a recall overwrite back to the cached text. */
    static boolean repair(Object bean) {
        if (!isBean(bean)) return false;
        String c = content(bean);
        if (!looksLikeRecall(c)) return false;
        String k = key(bean);
        String original = k.isEmpty() ? null : CONTENT.get(k);
        if (original == null) {
            Log.i(TAG, "recall overwrite but nothing cached key=" + k + " hint=" + c);
            return false;
        }
        setContent(bean, original);
        Integer ct = CONTENT_TYPE.get(k);
        int before = contentType(bean);
        if (ct != null && ct > 0 && ct != before) {
            setContentType(bean, ct);
        }
        Log.i(TAG, "recall overwrite undone key=" + k + " restored=" + original.length()
                + " chars contentType " + before + "->" + (ct == null ? before : ct));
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
