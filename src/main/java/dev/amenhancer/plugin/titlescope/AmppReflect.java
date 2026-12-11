package dev.amenhancer.plugin.titlescope;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Reflection utilities for inspecting AM++ internal classes and Kotlin-mangled internal methods.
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

    static List<Method> findMethods(Class<?> owner, String baseName, int paramCount) {
        List<Method> result = new ArrayList<>();
        if (owner == null || baseName == null) {
            return result;
        }
        String mangledPrefix = baseName + "$";
        for (Method m : owner.getDeclaredMethods()) {
            if (m.isBridge() || m.isSynthetic()) {
                continue;
            }
            String name = m.getName();
            if ((name.equals(baseName) || name.startsWith(mangledPrefix))
                    && m.getParameterCount() == paramCount) {
                m.setAccessible(true);
                result.add(m);
            }
        }
        return result;
    }

    static List<Method> findAllMethodsByName(Class<?> owner, String baseName) {
        List<Method> result = new ArrayList<>();
        if (owner == null || baseName == null) {
            return result;
        }
        String mangledPrefix = baseName + "$";
        for (Method m : owner.getDeclaredMethods()) {
            if (m.isBridge() || m.isSynthetic()) {
                continue;
            }
            String name = m.getName();
            if (name.equals(baseName) || name.startsWith(mangledPrefix)) {
                m.setAccessible(true);
                result.add(m);
            }
        }
        return result;
    }

    static Method findMethod(Class<?> owner, String baseName, int paramCount) {
        List<Method> matches = findMethods(owner, baseName, paramCount);
        return matches.isEmpty() ? null : matches.get(0);
    }

    static Method findNoArgMethod(Class<?> owner, String baseName) {
        return findMethod(owner, baseName, 0);
    }

    static Object getFieldOrNull(Object instance, String fieldName) {
        if (instance == null || fieldName == null) {
            return null;
        }
        Class<?> current = instance.getClass();
        while (current != null && current != Object.class) {
            try {
                Field f = current.getDeclaredField(fieldName);
                f.setAccessible(true);
                return f.get(instance);
            } catch (NoSuchFieldException ignored) {
                current = current.getSuperclass();
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }

    static Object callNoArgOrNull(Object instance, String methodName) {
        if (instance == null || methodName == null) {
            return null;
        }
        Class<?> current = instance.getClass();
        while (current != null && current != Object.class) {
            Method m = findNoArgMethod(current, methodName);
            if (m != null) {
                try {
                    return m.invoke(instance);
                } catch (Throwable ignored) {
                    return null;
                }
            }
            current = current.getSuperclass();
        }
        return null;
    }

    static String readStringProperty(Object instance, String getterName, String fieldName) {
        Object value = callNoArgOrNull(instance, getterName);
        if (value == null) {
            value = getFieldOrNull(instance, fieldName);
        }
        return value instanceof String ? (String) value : null;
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
