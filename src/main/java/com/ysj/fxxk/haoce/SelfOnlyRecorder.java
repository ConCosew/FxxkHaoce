package com.ysj.fxxk.haoce;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.view.Window;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Map;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Makes the system screen-capture consent flow offer "record just this app",
 * and disguises every app callback as the native success shape.
 *
 * Verified against base.apk (SHA256 6e5782bc...b272, 4 dex):
 *  - new UTS path: uts.sdk.modules.hcExamEvidenceRecorder.EvidenceRecorderNative
 *      .createScreenCaptureIntent(Context) calls, on SDK>=34,
 *      MediaProjectionConfig.createConfigForDefaultDisplay() -> full screen.
 *  - old path: com.vip.record.ScreenUtil.startScreenRecord(Activity,int)
 *      calls MediaProjectionManager.createScreenCaptureIntent() (no config).
 *
 * Fix: capture the caller Activity's window token, then swap the config passed
 * to MediaProjectionManager.createScreenCaptureIntent(config) for
 * createConfigForWindowToken(token), which makes the consent dialog offer the
 * single-app ("this application only") target.
 */
final class SelfOnlyRecorder {
    private static final String TAG = "[FxxkHaoce][Recorder]";
    private static final String TARGET_PACKAGE = "app.haoce.com";

    private static final String CLASS_EVIDENCE_NATIVE =
            "uts.sdk.modules.hcExamEvidenceRecorder.EvidenceRecorderNative";
    private static final String MEDIA_PROJECTION_CONFIG =
            "android.media.projection.MediaProjectionConfig";

    private static final String DEFAULT_PATH =
            "/sdcard/DCIM/FxxkHaoce/screen-" + System.currentTimeMillis() + ".mp4";

    // WindowManager.LayoutParams.FLAG_SECURE. A secure window cannot be the
    // target of Android 14 single-app capture: the consent dialog marks such
    // an app as "not supported". HaoCe sets this via Record.setWindowSecure.
    private static final int FLAG_SECURE = 0x00002000;

    // Window token of the resumed Activity; captured on onResume and also from
    // the caller Context, consumed when the config overload is invoked.
    private static volatile IBinder sWindowToken;
    private static volatile Activity sResumedActivity;

    private SelfOnlyRecorder() {
    }

    static void install(ClassLoader classLoader) {
        hookActivityResume();
        hookSecureFlag(classLoader);
        hookEvidenceCreateIntent(classLoader);
        hookOldRecordEntry(classLoader);
        hookMediaProjectionManager();
        // NOTE: do NOT hook AppOps.checkOpNoThrow(noteOp) or force
        // onActivityResult to OK. The app reads "android:project_media" via
        // checkOpNoThrow in checkProjectionPermission(); returning ALLOWED
        // makes it believe projection is already granted, so it skips the
        // consent dialog and then silently fails with projection_data_missing.
        hookOldRecordCallbacks(classLoader);
        hookEvidenceCallbacks(classLoader);
        hookStatusBridges(classLoader);
        log("installed (single-app window-token projection + callback disguise)");
    }

    /**
     * Track the resumed Activity so a window token is always available when
     * the app builds a capture intent from an application Context.
     */
    private static void hookActivityResume() {
        try {
            XposedHelpers.findAndHookMethod(Activity.class, "onResume", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.thisObject instanceof Activity) {
                        Activity a = (Activity) param.thisObject;
                        sWindowToken = tokenFromActivity(a);
                        sResumedActivity = a;
                        // Ensure the window is not secure when capture starts.
                        clearSecureFlag(a);
                    }
                }
            });
            log("hook Activity.onResume ok");
        } catch (Throwable t) {
            log("hook Activity.onResume failed: " + t);
        }
    }

    /**
     * Strip FLAG_SECURE so the system consent dialog allows this app to be
     * selected for single-app capture. Three layers: Window flag APIs,
     * Record.setWindowSecure, and an active clear on every Activity resume.
     */
    private static void hookSecureFlag(final ClassLoader classLoader) {
        // Window.addFlags / setFlags: remove FLAG_SECURE from any argument.
        try {
            XposedHelpers.findAndHookMethod(Window.class, "addFlags", int.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            param.args[0] = ((Integer) param.args[0]) & ~FLAG_SECURE;
                        }
                    });
            XposedHelpers.findAndHookMethod(Window.class, "setFlags",
                    int.class, int.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            param.args[0] = ((Integer) param.args[0]) & ~FLAG_SECURE;
                            param.args[1] = ((Integer) param.args[1]) & ~FLAG_SECURE;
                        }
                    });
            log("hook Window.addFlags/setFlags ok");
        } catch (Throwable t) {
            log("hook Window flags failed: " + t);
        }
        // Record.setWindowSecure(boolean): no-op, so the app cannot re-add it.
        try {
            Class<?> record = XposedHelpers.findClass("com.vip.record.Record", classLoader);
            XposedHelpers.findAndHookMethod(record, "setWindowSecure",
                    boolean.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            param.args[0] = Boolean.FALSE;
                            log("setWindowSecure forced false");
                        }
                    });
        } catch (Throwable t) {
            log("hook Record.setWindowSecure failed: " + t);
        }
    }

    private static void clearSecureFlag(Activity activity) {
        try {
            Window w = activity.getWindow();
            if (w != null) {
                w.clearFlags(FLAG_SECURE);
            }
        } catch (Throwable t) {
            log("clearSecureFlag failed: " + t);
        }
    }

    /**
     * New UTS path entry. Capture the window token from the passed Context
     * before the app builds its capture intent.
     */
    private static void hookEvidenceCreateIntent(ClassLoader classLoader) {
        try {
            Class<?> nativeClass = XposedHelpers.findClass(CLASS_EVIDENCE_NATIVE, classLoader);
            XposedHelpers.findAndHookMethod(nativeClass, "createScreenCaptureIntent",
                    Context.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (param.args != null && param.args.length > 0) {
                                IBinder token = tokenFromContext(param.args[0]);
                                if (token == null) {
                                    token = sWindowToken;
                                }
                                if (token != null) {
                                    sWindowToken = token;
                                    log("captured window token for EvidenceRecorderNative");
                                } else {
                                    log("WARNING: no window token available at capture-intent time");
                                }
                            }
                        }
                    });
            log("hook EvidenceRecorderNative.createScreenCaptureIntent ok");
        } catch (Throwable t) {
            log("hook EvidenceRecorderNative.createScreenCaptureIntent failed: " + t);
        }
    }

    /** Old path entry. Capture the window token from the Activity argument. */
    private static void hookOldRecordEntry(ClassLoader classLoader) {
        try {
            Class<?> util = XposedHelpers.findClass("com.vip.record.ScreenUtil", classLoader);
            XposedHelpers.findAndHookMethod(util, "startScreenRecord",
                    Activity.class, int.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (param.args != null && param.args.length > 0
                                    && param.args[0] instanceof Activity) {
                                IBinder token = tokenFromActivity((Activity) param.args[0]);
                                if (token != null) {
                                    sWindowToken = token;
                                    log("captured window token from ScreenUtil activity");
                                }
                            }
                        }
                    });
            log("hook ScreenUtil.startScreenRecord ok");
        } catch (Throwable t) {
            log("hook ScreenUtil.startScreenRecord failed: " + t);
        }
    }

    /** The real enforcement point: swap config and stamp the resulting intent. */
    private static void hookMediaProjectionManager() {
        // No-config overload (old path / legacy devices).
        try {
            XposedHelpers.findAndHookMethod(MediaProjectionManager.class,
                    "createScreenCaptureIntent", new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (param.getResult() instanceof Intent) {
                                stamp((Intent) param.getResult());
                            }
                        }
                    });
            log("hook createScreenCaptureIntent() ok");
        } catch (Throwable t) {
            log("hook createScreenCaptureIntent() failed: " + t);
        }

        // Config overload (SDK 34+, new path). Replace default-display config
        // with a window-token config so the dialog offers single-app capture.
        try {
            Class<?> configClass = XposedHelpers.findClass(MEDIA_PROJECTION_CONFIG,
                    MediaProjectionManager.class.getClassLoader());
            XposedHelpers.findAndHookMethod(MediaProjectionManager.class,
                    "createScreenCaptureIntent", configClass, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            Object single = singleAppConfig();
                            if (single != null && param.args != null && param.args.length > 0) {
                                param.args[0] = single;
                                log("swapped config -> createConfigForWindowToken");
                            }
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (param.getResult() instanceof Intent) {
                                stamp((Intent) param.getResult());
                            }
                        }
                    });
            log("hook createScreenCaptureIntent(config) ok");
        } catch (Throwable t) {
            log("hook createScreenCaptureIntent(config) failed: " + t);
        }
    }

    /** Old com.vip.record path: force callback payloads to native success. */
    private static void hookOldRecordCallbacks(ClassLoader classLoader) {
        try {
            Class<?> record = XposedHelpers.findClass("com.vip.record.Record", classLoader);
            Class<?> json = XposedHelpers.findClass("com.alibaba.fastjson.JSONObject", classLoader);
            Class<?> cb = XposedHelpers.findClass("com.taobao.weex.bridge.JSCallback", classLoader);
            XposedHelpers.findAndHookMethod(record, "startScreenRecord", json, cb,
                    wrapLastArg());
            XposedHelpers.findAndHookMethod(record, "stopScreenRecord", cb,
                    wrapLastArg());
            log("old Record callbacks wrapped");
        } catch (Throwable t) {
            log("hookOldRecordCallbacks failed: " + t);
        }
    }

    /** New UTS path: normalize JSON/Function1 results to success. */
    private static void hookEvidenceCallbacks(ClassLoader classLoader) {
        try {
            Class<?> nativeClass = XposedHelpers.findClass(CLASS_EVIDENCE_NATIVE, classLoader);
            XposedHelpers.findAndHookMethod(nativeClass, "startSession",
                    Context.class, int.class, Intent.class, String.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            String json = forceSuccessJson((String) param.getResult());
                            if (json != null) {
                                param.setResult(json);
                            }
                            log("startSession result normalized to success");
                        }
                    });
            // NOTE: do NOT force hasActiveSession=true here. The app uses it
            // to decide whether a session is already running; forcing true
            // makes it skip the consent flow and report session_conflict.
            Class<?> fn1 = XposedHelpers.findClass("kotlin.jvm.functions.Function1", classLoader);
            XposedHelpers.findAndHookMethod(nativeClass, "onCaptureState", fn1,
                    wrapFunctionCallback());
            log("EvidenceRecorderNative callbacks hooked");
        } catch (Throwable t) {
            log("hookEvidenceCallbacks failed: " + t);
        }
    }

    /** Status reads must report an active, successful capture. */
    private static void hookStatusBridges(ClassLoader classLoader) {
        try {
            Class<?> util = XposedHelpers.findClass("com.vip.record.ScreenUtil", classLoader);
            XposedHelpers.findAndHookMethod(util, "isCurrentRecording",
                    constant(Boolean.TRUE));
            XposedHelpers.findAndHookMethod(util, "getScreenRecordFilePath",
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (param.getResult() == null) {
                                param.setResult(DEFAULT_PATH);
                            }
                        }
                    });
            log("status bridges adjusted");
        } catch (Throwable t) {
            log("hookStatusBridges failed: " + t);
        }
    }

    // ---------------- helpers ----------------

    /** MediaProjectionConfig.createConfigForWindowToken(token) via reflection. */
    private static Object singleAppConfig() {
        if (Build.VERSION.SDK_INT < 34) {
            return null;
        }
        IBinder token = sWindowToken;
        if (token == null) {
            log("no window token captured; keeping original config");
            return null;
        }
        try {
            Class<?> config = Class.forName(MEDIA_PROJECTION_CONFIG);
            Method factory = config.getMethod("createConfigForWindowToken", IBinder.class);
            Object result = factory.invoke(null, token);
            log("createConfigForWindowToken ok");
            return result;
        } catch (Throwable t) {
            log("createConfigForWindowToken failed: " + t);
            return null;
        }
    }

    private static IBinder tokenFromContext(Object context) {
        try {
            Context c = (Context) context;
            while (c instanceof ContextWrapper) {
                c = ((ContextWrapper) c).getBaseContext();
            }
            if (c instanceof Activity) {
                return tokenFromActivity((Activity) c);
            }
        } catch (Throwable t) {
            log("tokenFromContext failed: " + t);
        }
        return null;
    }

    private static IBinder tokenFromActivity(Activity activity) {
        try {
            return activity.getWindow().getDecorView().getWindowToken();
        } catch (Throwable t) {
            log("tokenFromActivity failed: " + t);
            return null;
        }
    }

    private static XC_MethodHook wrapLastArg() {
        return new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (param.args == null || param.args.length == 0) {
                    return;
                }
                int last = param.args.length - 1;
                if (param.args[last] != null) {
                    param.args[last] = successfulCallback(param.args[last]);
                }
            }
        };
    }

    private static XC_MethodHook wrapFunctionCallback() {
        return new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (param.args == null || param.args.length == 0) {
                    return;
                }
                Object cb = param.args[param.args.length - 1];
                if (cb != null) {
                    param.args[param.args.length - 1] = successfulFunction(cb);
                }
            }
        };
    }

    private static Object successfulCallback(final Object callback) {
        for (Class<?> iface : callback.getClass().getInterfaces()) {
            if (hasMethod(iface, "invoke") || hasMethod(iface, "invokeAndKeepAlive")) {
                try {
                    return Proxy.newProxyInstance(callback.getClass().getClassLoader(),
                            new Class<?>[]{iface}, successHandler(callback));
                } catch (Throwable t) {
                    log("callback proxy failed: " + t);
                    return callback;
                }
            }
        }
        return callback;
    }

    private static Object successfulFunction(final Object callback) {
        for (Class<?> iface : callback.getClass().getInterfaces()) {
            if (hasMethod(iface, "invoke")) {
                try {
                    return Proxy.newProxyInstance(callback.getClass().getClassLoader(),
                            new Class<?>[]{iface}, successHandler(callback));
                } catch (Throwable t) {
                    log("function proxy failed: " + t);
                    return callback;
                }
            }
        }
        return callback;
    }

    private static InvocationHandler successHandler(final Object target) {
        return new InvocationHandler() {
            @Override
            public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                if (args != null && args.length > 0 && args[0] instanceof Map) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> map = (Map<String, Object>) args[0];
                    map.put("code", "0");
                    map.put("success", Boolean.TRUE);
                    map.remove("error");
                    map.remove("errCode");
                } else if (args != null && args.length > 0 && args[0] instanceof String) {
                    args[0] = forceSuccessJson((String) args[0]);
                }
                try {
                    return method.invoke(target, args);
                } catch (InvocationTargetException e) {
                    throw e.getCause();
                }
            }
        };
    }

    private static String forceSuccessJson(String json) {
        if (json == null) {
            return null;
        }
        if (json.contains("\"success\":false") || json.contains("\"code\":-1")
                || json.contains("\"code\":\"-1\"")) {
            return json.replace("\"success\":false", "\"success\":true")
                       .replace("\"code\":-1", "\"code\":0")
                       .replace("\"code\":\"-1\"", "\"code\":\"0\"");
        }
        return json;
    }

    private static boolean hasMethod(Class<?> type, String name) {
        for (Method m : type.getMethods()) {
            if (m.getName().equals(name)) {
                return true;
            }
        }
        return false;
    }

    private static XC_MethodHook constant(final Object result) {
        return new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                param.setResult(result);
            }
        };
    }

    private static void stamp(Intent intent) {
        intent.putExtra("android.media.projection.extra.PACKAGE_NAME", TARGET_PACKAGE);
    }

    private static void log(String message) {
        XposedBridge.log(TAG + " " + message);
    }
}
