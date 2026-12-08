package io.github.gkeyes.xhsantirecall;

import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Room-side write guard: refuse to overwrite a locally preserved message with the recall state
 * that arrives from the server when a conversation is re-opened.
 *
 * <p>No cache, no copies. The original text is already in the local row (the live revoke was
 * suppressed), so the only thing needed is: when an incoming entity carries a recall
 * {@code content_type} and the row already stored is not recall state, skip that write.
 */
final class RoomGuard {

    static final String TAG = "XhsAntiRecall";

    private static final String[] DAO_CANDIDATES = {
            "com.xingin.chatbase.db.dao.h",
    };

    private static Class<?> sDao;
    private static Class<?> sEntity;
    private static Field fContentType;
    private static Field fUuid;
    private static final List<Method> LOOKUPS = new ArrayList<>();

    private RoomGuard() {
    }

    static boolean init(ClassLoader cl) {
        for (String name : DAO_CANDIDATES) {
            try {
                Class<?> dao = Class.forName(name, false, cl);
                Class<?> entity = findEntity(dao);
                if (entity == null) continue;
                sDao = dao;
                sEntity = entity;
                break;
            } catch (Throwable ignored) {
            }
        }
        if (sDao == null) {
            Log.w(TAG, "dao not found");
            return false;
        }
        fContentType = field(sEntity, "contentType");
        fUuid = field(sEntity, "uuid");
        if (fContentType == null || fUuid == null) {
            Log.w(TAG, "entity fields missing; guard disabled");
            return false;
        }
        for (Method m : sDao.getDeclaredMethods()) {
            Class<?>[] ps = m.getParameterTypes();
            if (ps.length == 1 && ps[0] == String.class && m.getReturnType() == sEntity) {
                m.setAccessible(true);
                LOOKUPS.add(m);
            }
        }
        Log.i(TAG, "room guard ready: dao=" + sDao.getName() + " entity=" + sEntity.getName()
                + " lookups=" + LOOKUPS.size());
        return true;
    }

    private static Class<?> findEntity(Class<?> dao) {
        for (Method m : dao.getDeclaredMethods()) {
            Class<?>[] ps = m.getParameterTypes();
            if (ps.length != 1) continue;
            Class<?> p = ps[0];
            if (p == String.class || p.isPrimitive() || Iterable.class.isAssignableFrom(p)
                    || List.class.isAssignableFrom(p)) {
                continue;
            }
            if (field(p, "uuid") != null && field(p, "contentType") != null) return p;
        }
        return null;
    }

    static Class<?> dao() {
        return sDao;
    }

    static boolean isEntityType(Class<?> c) {
        return sEntity != null && c == sEntity;
    }

    static boolean isEntity(Object o) {
        return o != null && sEntity != null && sEntity.isInstance(o);
    }

    private static Field field(Class<?> cls, String name) {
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

    private static int contentType(Object e) {
        try {
            return fContentType.getInt(e);
        } catch (Throwable t) {
            return -1;
        }
    }

    private static String uuid(Object e) {
        try {
            Object v = fUuid.get(e);
            return v instanceof String ? (String) v : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 4 = recall tip, 10 = recall tip with "重新编辑" link. */
    static boolean isRecallState(Object e) {
        int ct = contentType(e);
        return ct == 4 || ct == 10;
    }

    /**
     * True when this write must be skipped: incoming recall state for a row that is still
     * intact locally.
     */
    static boolean shouldSkip(Object dao, Object entity) {
        if (!isEntity(entity) || !isRecallState(entity)) return false;
        String id = uuid(entity);
        if (id == null || id.isEmpty()) return false;
        Object existing = lookup(dao, id);
        if (existing == null) return false;
        if (isRecallState(existing)) return false; // already recalled locally: let the server win
        Log.i(TAG, "blocked recall overwrite uuid=" + id + " (local row intact)");
        return true;
    }

    private static Object lookup(Object dao, String id) {
        for (Method m : LOOKUPS) {
            try {
                Object row = m.invoke(dao, id);
                if (row != null && id.equals(uuid(row))) return row;
            } catch (Throwable ignored) {
            }
        }
        return null;
    }
}
