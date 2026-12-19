package dev.amenhancer.plugin.titlescope;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Reflection utilities for inspecting AM++ internal classes and Kotlin-mangled internal methods.
 * Heavy lookup methods are intended for one-time setup during {@code onLoad} or bridge capture;
 * hot hook callbacks must reuse pre-cached {@link Field} and {@link Method} handles.
 */
final class AmppReflect {
    private AmppReflect() {
    }

    static Class<?> loadClassOrNull(ClassLoader loader, String name) {
        if (loader == null || name == null) {
            return null;
        }
        try {
            return Class.forName(name, false, loader);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean isCompilerHelperName(String name) {
        return name.contains("$lambda$") || name.endsWith("$default") || name.contains("$$");
    }

    static List<Method> findMethods(Class<?> owner, String baseName, int paramCount) {
        List<Method> exactMatches = new ArrayList<>();
        List<Method> mangledMatches = new ArrayList<>();
        if (owner == null || baseName == null) {
            return exactMatches;
        }
        String mangledPrefix = baseName + "$";
        for (Method m : owner.getDeclaredMethods()) {
            String name = m.getName();
            if (m.isBridge() || m.isSynthetic() || isCompilerHelperName(name)) {
                continue;
            }
            if (m.getParameterCount() != paramCount) {
                continue;
            }
            if (name.equals(baseName)) {
                m.setAccessible(true);
                exactMatches.add(m);
            } else if (name.startsWith(mangledPrefix)) {
                m.setAccessible(true);
                mangledMatches.add(m);
            }
        }
        if (mangledMatches.isEmpty()) {
            return exactMatches;
        }
        if (exactMatches.isEmpty()) {
            return mangledMatches;
        }
        List<Method> result = new ArrayList<>(exactMatches.size() + mangledMatches.size());
        result.addAll(exactMatches);
        result.addAll(mangledMatches);
        return result;
    }

    static List<Method> findAllMethodsByName(Class<?> owner, String baseName) {
        List<Method> exactMatches = new ArrayList<>();
        List<Method> mangledMatches = new ArrayList<>();
        if (owner == null || baseName == null) {
            return exactMatches;
        }
        String mangledPrefix = baseName + "$";
        for (Method m : owner.getDeclaredMethods()) {
            String name = m.getName();
            if (m.isBridge() || m.isSynthetic() || isCompilerHelperName(name)) {
                continue;
            }
            if (name.equals(baseName)) {
                m.setAccessible(true);
                exactMatches.add(m);
            } else if (name.startsWith(mangledPrefix)) {
                m.setAccessible(true);
                mangledMatches.add(m);
            }
        }
        if (mangledMatches.isEmpty()) {
            return exactMatches;
        }
        if (exactMatches.isEmpty()) {
            return mangledMatches;
        }
        List<Method> result = new ArrayList<>(exactMatches.size() + mangledMatches.size());
        result.addAll(exactMatches);
        result.addAll(mangledMatches);
        return result;
    }

    static Method findMethod(Class<?> owner, String baseName, int paramCount) {
        List<Method> matches = findMethods(owner, baseName, paramCount);
        return matches.isEmpty() ? null : matches.get(0);
    }

    static Method findMethodInHierarchy(Class<?> owner, String baseName, int paramCount) {
        if (owner == null || baseName == null) {
            return null;
        }
        Class<?> current = owner;
        while (current != null && current != Object.class) {
            Method match = findMethod(current, baseName, paramCount);
            if (match != null) {
                return match;
            }
            current = current.getSuperclass();
        }
        return null;
    }

    static Field findFieldInHierarchy(Class<?> owner, String fieldName) {
        if (owner == null || fieldName == null) {
            return null;
        }
        Class<?> current = owner;
        while (current != null && current != Object.class) {
            try {
                Field f = current.getDeclaredField(fieldName);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
                current = current.getSuperclass();
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }

    static Object getFieldFast(Field field, Object instance) {
        if (field == null || instance == null) {
            return null;
        }
        try {
            return field.get(instance);
        } catch (Throwable ignored) {
            return null;
        }
    }

    static String getStringFieldFast(Field field, Object instance) {
        Object v = getFieldFast(field, instance);
        return v instanceof String ? (String) v : null;
    }

    static Object enumConstant(Class<?> enumClass, String constantName) {
        if (enumClass == null || !enumClass.isEnum() || constantName == null) {
            return null;
        }
        Object[] constants = enumClass.getEnumConstants();
        if (constants == null) {
            return null;
        }
        for (Object item : constants) {
            if (item instanceof Enum<?> && ((Enum<?>) item).name().equals(constantName)) {
                return item;
            }
        }
        return null;
    }
}
