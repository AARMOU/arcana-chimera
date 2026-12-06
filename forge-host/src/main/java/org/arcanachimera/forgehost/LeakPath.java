package org.arcanachimera.forgehost;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Dec 6, test tool: which static field or thread still reaches an object that should be gone (a finished game). Walks
 * every static field of Forge's and the host's classes, and every live thread, by reflection, and prints the chain
 * of fields from the first root that reaches the target. Needs --add-opens for java.base packages.
 */
final class LeakPath {
    private LeakPath() { }

    private static final class Step {
        final Object obj; final Step parent; final String how;
        Step(Object obj, Step parent, String how) { this.obj = obj; this.parent = parent; this.how = how; }
    }

    static String find(Object target, int maxObjects) {
        Map<Object, Boolean> seen = new IdentityHashMap<>();
        ArrayDeque<Step> queue = new ArrayDeque<>();
        Object unsafe = null;
        java.lang.reflect.Method shouldInit = null;
        try {
            Class<?> uc = Class.forName("sun.misc.Unsafe");
            Field u = uc.getDeclaredField("theUnsafe");
            u.setAccessible(true);
            unsafe = u.get(null);
            shouldInit = uc.getMethod("shouldBeInitialized", Class.class);
        } catch (Throwable ignored) { }
        for (Class<?> c : classes()) {
            // only classes already in use: reading a static field would start any other class
            try { if (unsafe == null || (Boolean) shouldInit.invoke(unsafe, c)) continue; } catch (Throwable t) { continue; }
            Field[] fields;
            try { fields = c.getDeclaredFields(); } catch (Throwable t) { continue; }
            for (Field f : fields) {
                if (!Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
                try {
                    f.setAccessible(true);
                    Object v = f.get(null);
                    if (v != null && seen.put(v, Boolean.TRUE) == null) queue.add(new Step(v, null, "static " + c.getName() + "." + f.getName()));
                } catch (Throwable ignored) { }
            }
        }
        for (Thread t : Thread.getAllStackTraces().keySet())
            if (seen.put(t, Boolean.TRUE) == null) queue.add(new Step(t, null, "thread '" + t.getName() + "'"));
        Map<Class<?>, List<Field>> fieldCache = new IdentityHashMap<>();
        int visited = 0;
        while (!queue.isEmpty() && visited < maxObjects) {
            Step s = queue.poll();
            visited++;
            if (s.obj == target) return chain(s);
            Class<?> c = s.obj.getClass();
            if (c.isArray()) {
                if (c.getComponentType().isPrimitive()) continue;
                int n = Array.getLength(s.obj);
                for (int i = 0; i < n; i++) {
                    Object v = Array.get(s.obj, i);
                    if (v != null && seen.put(v, Boolean.TRUE) == null) queue.add(new Step(v, s, "[" + i + "]"));
                }
                continue;
            }
            if (s.obj instanceof Class || s.obj instanceof java.lang.ref.Reference && !(s.obj instanceof Thread)) {
                if (s.obj instanceof java.lang.ref.Reference) continue; // weak/soft: not a leak
            }
            for (Field f : fieldsOf(c, fieldCache)) {
                try {
                    Object v = f.get(s.obj);
                    if (v != null && seen.put(v, Boolean.TRUE) == null) queue.add(new Step(v, s, "." + f.getName()));
                } catch (Throwable ignored) { }
            }
        }
        return "not reached from statics or threads (" + visited + " objects walked)";
    }

    private static List<Field> fieldsOf(Class<?> c, Map<Class<?>, List<Field>> cache) {
        List<Field> r = cache.get(c);
        if (r != null) return r;
        r = new ArrayList<>();
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            Field[] fs;
            try { fs = k.getDeclaredFields(); } catch (Throwable t) { continue; }
            for (Field f : fs) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
                if (k == java.lang.ref.Reference.class && f.getName().equals("referent")) continue;
                try { f.setAccessible(true); r.add(f); } catch (Throwable ignored) { }
            }
        }
        cache.put(c, r);
        return r;
    }

    private static String chain(Step s) {
        List<String> parts = new ArrayList<>();
        for (Step x = s; x != null; x = x.parent) parts.add(x.how + " (" + x.obj.getClass().getName() + ")");
        Collections.reverse(parts);
        return String.join("\n    ", parts);
    }

    private static List<Class<?>> classes() {
        List<Class<?>> out = new ArrayList<>();
        ClassLoader loader = LeakPath.class.getClassLoader();
        for (String entry : System.getProperty("java.class.path").split(java.io.File.pathSeparator)) {
            java.io.File f = new java.io.File(entry);
            if (f.isDirectory()) {
                walk(f, f, out, loader);
            } else if (f.getName().endsWith(".jar")) {
                try (JarFile jar = new JarFile(f)) {
                    for (Enumeration<JarEntry> e = jar.entries(); e.hasMoreElements(); ) {
                        String n = e.nextElement().getName();
                        if (n.endsWith(".class") && (n.startsWith("forge/") || n.startsWith("org/arcanachimera/")))
                            load(n, out, loader);
                    }
                } catch (Exception ignored) { }
            }
        }
        return out;
    }

    private static void walk(java.io.File root, java.io.File dir, List<Class<?>> out, ClassLoader loader) {
        java.io.File[] files = dir.listFiles();
        if (files == null) return;
        for (java.io.File f : files) {
            if (f.isDirectory()) walk(root, f, out, loader);
            else if (f.getName().endsWith(".class")) load(root.toPath().relativize(f.toPath()).toString().replace('\\', '/'), out, loader);
        }
    }

    private static void load(String path, List<Class<?>> out, ClassLoader loader) {
        String name = path.substring(0, path.length() - 6).replace('/', '.');
        try { out.add(Class.forName(name, false, loader)); } catch (Throwable ignored) { }
    }
}
