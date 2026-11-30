package com.ysj.fxxk.haoce;

import android.app.Application;
import android.app.Activity;
import android.content.Context;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.CopyOnWriteArrayList;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Defeats HaoCe's "app switch / left foreground" detection.
 *
 * Verified against base.apk (classes4.dex):
 *  - EvidenceRecorderNative.isAppInForeground(Context): iterates
 *    ActivityManager.getRunningAppProcesses(), returns true only when the app
 *    process importance == 100 (IMPORTANCE_FOREGROUND).
 *  - EvidenceRecorderNative.dispatchCaptureState(Function1,String) posts a
 *    JS callback carrying "capture_state" = "capture_interrupted".
 *  - publishCaptureInterruption / clearCaptureInterruption maintain the
 *    interruption state.
 *  - MediaProjectionService.interruptCapture(String) builds the interrupted
 *    status snapshot and actually stops capture.
 *
 * Strategy: keep the app believing it is continuously in the foreground and
 * never emit/execute an interruption.
 */
final class CutScreenHook {
    private static final String TAG = "[FxxkHaoce][CutScreen]";
    private static final String NATIVE =
            "uts.sdk.modules.hcExamEvidenceRecorder.EvidenceRecorderNative";
    private static final String MPS =
            "uts.sdk.modules.hcExamEvidenceRecorder.MediaProjectionService";

    private CutScreenHook() {
    }

    static void install(ClassLoader classLoader) {
        hookForeground(classLoader);
        hookInterruption(classLoader);
        hookCaptureState(classLoader);
        hookLifecycleCallbacks();
        hookUTSListeners(classLoader);
        hookWindowFocus(classLoader);
        log("installed");
    }

    /**
     * Wrap every ActivityLifecycleCallbacks the app registers so that pause
     * and stop events never reach the JS layer (DCloud UTS registers these to
     * notify onAppActivityPause/onAppActivityStop). Resume/start pass through.
     */
    private static void hookLifecycleCallbacks() {
        try {
            XposedHelpers.findAndHookMethod(Application.class,
                    "registerActivityLifecycleCallbacks",
                    Application.ActivityLifecycleCallbacks.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (param.args != null && param.args.length > 0
                                    && param.args[0] != null) {
                                Object wrapped = wrapLifecycleCallback(param.args[0]);
                                if (wrapped != null) {
                                    param.args[0] = wrapped;
                                }
                            }
                        }
                    });
            log("hook registerActivityLifecycleCallbacks ok");
        } catch (Throwable t) {
            log("hook registerActivityLifecycleCallbacks failed: " + t);
        }
    }

    private static Object wrapLifecycleCallback(final Object callback) {
        final Class<?> iface = Application.ActivityLifecycleCallbacks.class;
        if (!iface.isInstance(callback)) {
            return null;
        }
        try {
            return Proxy.newProxyInstance(callback.getClass().getClassLoader(),
                    new Class<?>[]{iface}, new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args)
                                throws Throwable {
                            String name = method.getName();
                            if ("onActivityPaused".equals(name)
                                    || "onActivityStopped".equals(name)
                                    || "onActivitySaveInstanceState".equals(name)) {
                                // Swallow the "app left foreground" signal.
                                return null;
                            }
                            try {
                                return method.invoke(callback, args);
                            } catch (InvocationTargetException e) {
                                throw e.getCause();
                            }
                        }
                    });
        } catch (Throwable t) {
            log("wrapLifecycleCallback failed: " + t);
            return null;
        }
    }

    /**
     * Source-level cut: DCloud UTS registers JS pause/stop listeners into
     * AndroidUTSContext's CopyOnWriteArrayList fields, and the (heavily
     * obfuscated, widely scattered) lifecycle dispatch iterates those same
     * lists to fire onAppActivityPause/onAppActivityStop in JS.
     *
     * Returning a FRESH empty list on every get isolates both the add and the
     * iterate sides: registered callbacks go into a discarded list, and the
     * dispatcher always iterates a different empty list. No JS pause/stop
     * callback can ever fire, regardless of which obfuscated method dispatches.
     */
    private static void hookUTSListeners(ClassLoader cl) {
        try {
            Class<?> ctx = XposedHelpers.findClass(
                    "io.dcloud.uts.android.AndroidUTSContext", cl);
            XC_MethodHook empty = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(new CopyOnWriteArrayList<Object>());
                }
            };
            String[] getters = {
                    "getPauseListenFunc",
                    "getStopListenFunc",
                    "getOnTrimMemoryListenFunc"
            };
            int ok = 0;
            for (String g : getters) {
                try {
                    XposedHelpers.findAndHookMethod(ctx, g, empty);
                    ok++;
                } catch (Throwable t) {
                    log("hook " + g + " skipped: " + t);
                }
            }
            log("hook UTS listen getters ok (" + ok + "/" + getters.length + ")");
        } catch (Throwable t) {
            log("hookUTSListeners failed: " + t);
        }
    }

    /** Force every window focus loss to look like focus retained. */
    private static void hookWindowFocus(ClassLoader cl) {
        try {
            XposedHelpers.findAndHookMethod(Activity.class,
                    "onWindowFocusChanged", boolean.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (param.args != null && param.args.length > 0) {
                                param.args[0] = Boolean.TRUE;
                            }
                        }
                    });
            log("hook Activity.onWindowFocusChanged ok");
        } catch (Throwable t) {
            log("hook onWindowFocusChanged failed: " + t);
        }
    }

    /** Force "app is in foreground" and foreground status reports to true. */
    private static void hookForeground(final ClassLoader cl) {
        try {
            Class<?> nativeClass = XposedHelpers.findClass(NATIVE, cl);
            XposedHelpers.findAndHookMethod(nativeClass, "isAppInForeground",
                    Context.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            param.setResult(Boolean.TRUE);
                        }
                    });
            log("isAppInForeground -> true");
        } catch (Throwable t) {
            log("hook isAppInForeground failed: " + t);
        }
        // recordCaptureStatus(..., boolean foreground): force the flag true.
        try {
            Class<?> nativeClass = XposedHelpers.findClass(NATIVE, cl);
            XposedHelpers.findAndHookMethod(nativeClass, "recordCaptureStatus",
                    Context.class, String.class, String.class, String.class,
                    boolean.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (param.args != null && param.args.length >= 5) {
                                param.args[4] = Boolean.TRUE;
                            }
                        }
                    });
            log("recordCaptureStatus foreground flag -> true");
        } catch (Throwable t) {
            log("hook recordCaptureStatus failed: " + t);
        }
    }

    /** Suppress any capture-interruption publication/state mutation. */
    private static void hookInterruption(final ClassLoader cl) {
        // publishCaptureInterruption(JSONObject) -> no-op
        try {
            Class<?> nativeClass = XposedHelpers.findClass(NATIVE, cl);
            XposedHelpers.findAndHookMethod(nativeClass,
                    "publishCaptureInterruption$hc_exam_evidence_recorder_release",
                    org.json.JSONObject.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            param.setResult(null);
                            log("publishCaptureInterruption suppressed");
                        }
                    });
        } catch (Throwable t) {
            log("hook publishCaptureInterruption failed: " + t);
        }
        // clearCaptureInterruption() -> no-op (don't let it flip state either)
        try {
            Class<?> nativeClass = XposedHelpers.findClass(NATIVE, cl);
            XposedHelpers.findAndHookMethod(nativeClass,
                    "clearCaptureInterruption$hc_exam_evidence_recorder_release",
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            param.setResult(null);
                        }
                    });
        } catch (Throwable t) {
            log("hook clearCaptureInterruption failed: " + t);
        }
        // MediaProjectionService.interruptCapture(String) -> false, no effect.
        try {
            Class<?> mps = XposedHelpers.findClass(MPS, cl);
            XposedHelpers.findAndHookMethod(mps, "interruptCapture",
                    String.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            param.setResult(Boolean.FALSE);
                            log("interruptCapture(" + param.args[0] + ") -> false");
                        }
                    });
        } catch (Throwable t) {
            log("hook interruptCapture failed: " + t);
        }
    }

    /**
     * dispatchCaptureState posts a callback to the JS layer. Drop the post
     * entirely when it would carry an interruption, so the front-end never
     * learns that a switch happened.
     */
    private static void hookCaptureState(final ClassLoader cl) {
        try {
            Class<?> nativeClass = XposedHelpers.findClass(NATIVE, cl);
            XposedHelpers.findAndHookMethod(nativeClass, "dispatchCaptureState",
                    Class.forName("kotlin.jvm.functions.Function1"), String.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            param.setResult(null);
                            log("dispatchCaptureState suppressed");
                        }
                    });
        } catch (Throwable t) {
            // Fall back to a classloader-based lookup if Class.forName misses.
            try {
                Class<?> nativeClass = XposedHelpers.findClass(NATIVE, cl);
                Class<?> fn1 = XposedHelpers.findClass("kotlin.jvm.functions.Function1", cl);
                XposedHelpers.findAndHookMethod(nativeClass, "dispatchCaptureState",
                        fn1, String.class, new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                param.setResult(null);
                                log("dispatchCaptureState suppressed (fallback)");
                            }
                        });
            } catch (Throwable t2) {
                log("hook dispatchCaptureState failed: " + t + " / " + t2);
            }
        }
    }

    private static void log(String message) {
        XposedBridge.log(TAG + " " + message);
    }
}
