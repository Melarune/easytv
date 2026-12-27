/* 模块 DEX 类加载器：宿主契约（SDK/Android/Spider）走父加载器共享同一类型身份，
 * 模块实现与私有依赖优先从自己的包加载。对齐技能包 sample 的 ModuleClassLoader，
 * 阶段1不做 bundled 独立运行库（skin 未接入），故共享表固定。 */
package com.fongmi.android.tv.vpm;

import dalvik.system.DexClassLoader;

import java.net.URL;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashSet;

final class VpmClassLoader extends DexClassLoader {

    VpmClassLoader(String archive, String cache, String nativePath, ClassLoader parent) {
        super(archive, cache, nativePath, parent);
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        if (shared(name)) return super.loadClass(name, resolve);
        synchronized (this) {
            Class<?> value = findLoadedClass(name);
            if (value == null) {
                try {
                    value = findClass(name);
                } catch (ClassNotFoundException absent) {
                    value = super.loadClass(name, false);
                }
            }
            if (resolve) resolveClass(value);
            return value;
        }
    }

    @Override
    public URL getResource(String name) {
        URL local = findResource(name);
        return local == null ? super.getResource(name) : local;
    }

    @Override
    public Enumeration<URL> getResources(String name) throws java.io.IOException {
        LinkedHashSet<URL> urls = new LinkedHashSet<>(Collections.list(findResources(name)));
        urls.addAll(Collections.list(getParent().getResources(name)));
        return Collections.enumeration(urls);
    }

    private boolean shared(String name) {
        return name.startsWith("java.")
                || name.startsWith("javax.")
                || name.startsWith("android.")
                || name.startsWith("org.json.")
                || name.startsWith("androidx.")
                || name.startsWith("kotlin.")
                || name.startsWith("j$.")
                || name.startsWith("okhttp3.")
                || name.startsWith("okio.")
                || name.startsWith("com.google.gson.")
                || name.startsWith("com.google.android.material.")
                || name.startsWith("com.whl.quickjs.")
                || name.startsWith("com.fongmi.vodplus.module.")
                || name.startsWith("com.github.catvod.")
                || name.startsWith("com.fongmi.android.tv.")
                || name.startsWith("com.fongmi.legado.LegadoInteraction")
                || name.equals("com.fongmi.legado.LegadoImageRequest");
    }
}
