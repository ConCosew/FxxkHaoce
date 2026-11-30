package com.ysj.fxxk.haoce;

import android.content.Context;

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
        log("installed");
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
