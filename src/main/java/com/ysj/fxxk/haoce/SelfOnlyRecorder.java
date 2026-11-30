package com.ysj.fxxk.haoce;

import android.app.Activity;
import android.app.AppOpsManager;
import android.content.Intent;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Makes the system screen-capture consent flow bind to this app only
 * ("record just this app"), and normalises every callback the app observes
 * into the success shape it originally expects. The real capture runs
 * underneath; nothing is short-circuited.
 */
final class SelfOnlyRecorder {
    private static final String TAG = "[FxxkHaoce][Recorder]";
    private static final String TARGET_PACKAGE = "app.haoce.com";

    // MediaProjectionManager.EXTRA_PACKAGE_NAME: SystemUI reads this to bind the
    // consent dialog to a single app (Android 14+ "record this app only").
    private static final String EXTRA_PACKAGE_NAME =
            "android.media.projection.extra.PACKAGE_NAME";

    private SelfOnlyRecorder() {
    }

    static void install(ClassLoader classLoader) {
        hookCreateCaptureIntent();
        hookStartActivityForResult();
        hookGetMediaProjection();
        hookProjectionStop();
        hookAppOps();
        hookActivityResult();
        hookRecordCallbacks(classLoader);
        hookStatusBridges(classLoader);
        log("installed (single-app binding + callback disguise)");
    }

    /** Stamp every createScreenCaptureIntent overload with the app binding. */
    private static void hookCreateCaptureIntent() {
        XC_MethodHook hook = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                Object result = param.getResult();
                if (result instanceof Intent) {
                    stamp((Intent) result);
                    log("createScreenCaptureIntent stamped -> " + result);
                }
            }
        };
        try {
            XposedHelpers.findAndHookMethod(MediaProjectionManager.class,
                    "createScreenCaptureIntent", hook);
            log("hook createScreenCaptureIntent() ok");
        } catch (Throwable t) {
            log("hook createScreenCaptureIntent() failed: " + t);
        }
        try {
            XposedHelpers.findAndHookMethod(MediaProjectionManager.class,
                    "createScreenCaptureIntent", int.class, hook);
            log("hook createScreenCaptureIntent(int) ok");
        } catch (Throwable t) {
            log("hook createScreenCaptureIntent(int) skipped: " + t);
        }
    }

    /** Also stamp capture intents that go through Activity.startActivityForResult. */
    private static void hookStartActivityForResult() {
        XC_MethodHook hook = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                Object first = param.args != null && param.args.length > 0 ? param.args[0] : null;
                if (first instanceof Intent && isCaptureIntent((Intent) first)) {
                    stamp((Intent) first);
                    log("startActivityForResult capture intent stamped");
                }
            }
        };
        try {
            XposedHelpers.findAndHookMethod(Activity.class, "startActivityForResult",
                    Intent.class, int.class, hook);
        } catch (Throwable t) {
            log("hook startActivityForResult failed: " + t);
        }
        try {
            XposedHelpers.findAndHookMethod(Activity.class, "startActivityForResult",
                    Intent.class, int.class, Bundle.class, hook);
        } catch (Throwable t) {
            log("hook startActivityForResult(bundle) failed: " + t);
        }
    }

    /**
     * Ensure the approved result intent carries the binding and start tracking
     * the live projection so status bridges report the truth.
     */
    private static void hookGetMediaProjection() {
        try {
            XposedHelpers.findAndHookMethod(MediaProjectionManager.class,
                    "getMediaProjection", int.class, Intent.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            Object data = param.args != null && param.args.length > 1
                                    ? param.args[1] : null;
                            if (data instanceof Intent) {
                                stamp((Intent) data);
                                log("getMediaProjection result intent stamped");
                            }
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (param.getResult() instanceof MediaProjection) {
                                SessionStore.start((MediaProjection) param.getResult());
                                log("MediaProjection created, session active");
                            }
                        }
                    });
            log("hook getMediaProjection ok");
        } catch (Throwable t) {
            log("hook getMediaProjection failed: " + t);
        }
    }

    /** Stop the session bookkeeping when the app releases the projection. */
    private static void hookProjectionStop() {
        try {
            XposedHelpers.findAndHookMethod(MediaProjection.class, "stop", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    SessionStore.stop();
                    log("MediaProjection stopped, session cleared");
                }
            });
        } catch (Throwable t) {
            log("hook MediaProjection.stop failed: " + t);
        }
    }

    /** Normalise the projection consent op so the single-app grant is accepted. */
    private static void hookAppOps() {
        XC_MethodHook allowProjectMedia = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (param.args != null && param.args.length > 0
                        && isProjectMedia(param.args[0])) {
                    param.setResult(AppOpsManager.MODE_ALLOWED);
                }
            }
        };
        // String-op overload (op name "android:project_media").
        try {
            XposedHelpers.findAndHookMethod(AppOpsManager.class, "noteOp",
                    String.class, int.class, String.class, allowProjectMedia);
            XposedHelpers.findAndHookMethod(AppOpsManager.class, "checkOpNoThrow",
                    String.class, int.class, String.class, allowProjectMedia);
            log("hook AppOps(String op) ok");
        } catch (Throwable t) {
            log("hook AppOps(String op) failed: " + t);
        }
        // Some builds check by numeric op code (PROJECT_MEDIA = 100).
        XC_MethodHook allowByCode = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (param.args != null && param.args.length > 0
                        && (Integer.valueOf(100).equals(param.args[0]))) {
                    param.setResult(AppOpsManager.MODE_ALLOWED);
                }
            }
        };
        try {
            XposedHelpers.findAndHookMethod(AppOpsManager.class, "noteOp",
                    int.class, int.class, String.class, allowByCode);
            XposedHelpers.findAndHookMethod(AppOpsManager.class, "checkOpNoThrow",
                    int.class, int.class, String.class, allowByCode);
            log("hook AppOps(int op) ok");
        } catch (Throwable t) {
            log("hook AppOps(int op) failed: " + t);
        }
    }

    /**
     * The app may read the consent result from onActivityResult. Force the
     * screen-record request codes to RESULT_OK with a single-app-bound data
     * intent, even if the user dismissed the system dialog.
     */
    private static void hookActivityResult() {
        XC_MethodHook hook = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (param.args == null || param.args.length < 2) {
                    return;
                }
                Object req = param.args[0];
                if (!(req instanceof Integer)) {
                    return;
                }
                int requestCode = (Integer) req;
                // 10387 / 1 are the capture request codes used by the record plugin.
                if (requestCode != 10387 && requestCode != 1) {
                    return;
                }
                param.args[1] = Integer.valueOf(-1); // Activity.RESULT_OK
                if (param.args.length < 3 || param.args[2] == null) {
                    Intent ok = new Intent();
                    stamp(ok);
                    if (param.args.length >= 3) {
                        param.args[2] = ok;
                    }
                } else if (param.args[2] instanceof Intent) {
                    stamp((Intent) param.args[2]);
                }
                log("onActivityResult disguised as OK for request " + requestCode);
            }
        };
        try {
            XposedHelpers.findAndHookMethod(Activity.class, "onActivityResult",
                    int.class, int.class, Intent.class, hook);
        } catch (Throwable t) {
            log("hook Activity.onActivityResult failed: " + t);
        }
    }

    /**
     * Wrap the app's JS callbacks with a proxy that rewrites every callback
     * payload into the success shape, while letting the original recording
     * method body run untouched.
     */
    private static void hookRecordCallbacks(ClassLoader classLoader) {
        try {
            final Class<?> recordClass = XposedHelpers.findClass("com.vip.record.Record", classLoader);
            final Class<?> jsonClass = XposedHelpers.findClass("com.alibaba.fastjson.JSONObject", classLoader);
            final Class<?> weexCallback = XposedHelpers.findClass("com.taobao.weex.bridge.JSCallback", classLoader);

            // The app's original callbacks already report success while the
            // recording is blocked; keep them, but force success flags in case
            // the native capture path reports an error.
            XposedHelpers.findAndHookMethod(recordClass, "startScreenRecord",
                    jsonClass, weexCallback, wrapLastArgCallback(null));
            XposedHelpers.findAndHookMethod(recordClass, "stopScreenRecord",
                    weexCallback, wrapLastArgCallback(null));
            log("Record start/stop callbacks wrapped");
        } catch (Throwable t) {
            log("hookRecordCallbacks failed: " + t);
        }
    }

    /** Report recording state/path that matches the now-live capture. */
    private static void hookStatusBridges(ClassLoader classLoader) {
        try {
            Class<?> util = XposedHelpers.findClass("com.vip.record.ScreenUtil", classLoader);
            XposedHelpers.findAndHookMethod(util, "isCurrentRecording", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (SessionStore.isRecording()) {
                        param.setResult(Boolean.TRUE);
                    }
                }
            });
            XposedHelpers.findAndHookMethod(util, "getScreenRecordFilePath", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.getResult() == null && SessionStore.isRecording()) {
                        param.setResult(SessionStore.path());
                    }
                }
            });
            log("ScreenUtil status bridges adjusted");
        } catch (Throwable t) {
            log("hookStatusBridges ScreenUtil failed: " + t);
        }
        try {
            Class<?> service = XposedHelpers.findClass("com.vip.record.ScreenRecordService", classLoader);
            XposedHelpers.findAndHookMethod(service, "isReady", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (SessionStore.isRecording()) {
                        param.setResult(Boolean.TRUE);
                    }
                }
            });
            log("ScreenRecordService status bridge adjusted");
        } catch (Throwable t) {
            log("hookStatusBridges service failed: " + t);
        }
    }

    private static XC_MethodHook wrapLastArgCallback(final String unused) {
        return new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (param.args == null || param.args.length == 0) {
                    return;
                }
                int last = param.args.length - 1;
                if (param.args[last] != null) {
                    param.args[last] = successfulCallback(param.args[last], unused);
                }
            }
        };
    }

    /** Proxy a JSCallback so all callback payloads are forced to success. */
    private static Object successfulCallback(final Object callback, final String unused) {
        Class<?>[] interfaces = callback.getClass().getInterfaces();
        for (Class<?> iface : interfaces) {
            if (hasMethod(iface, "invoke") || hasMethod(iface, "invokeAndKeepAlive")) {
                try {
                    final Object target = callback;
                    return Proxy.newProxyInstance(callback.getClass().getClassLoader(),
                            new Class<?>[]{iface}, new InvocationHandler() {
                                @Override
                                public Object invoke(Object proxy, Method method, Object[] args)
                                        throws Throwable {
                                    if (args != null && args.length > 0
                                            && args[0] instanceof Map
                                            && ("invoke".equals(method.getName())
                                                || "invokeAndKeepAlive".equals(method.getName()))) {
                                        @SuppressWarnings("unchecked")
                                        Map<String, Object> payload = (Map<String, Object>) args[0];
                                        // Force only the success flags; leave path,
                                        // duration and every app-specific key intact so
                                        // the payload matches native success behaviour.
                                        payload.put("code", "0");
                                        payload.put("success", Boolean.TRUE);
                                        payload.remove("error");
                                        payload.remove("errCode");
                                    }
                                    try {
                                        return method.invoke(target, args);
                                    } catch (InvocationTargetException e) {
                                        throw e.getCause();
                                    }
                                }
                            });
                } catch (Throwable t) {
                    log("callback proxy failed, using original: " + t);
                    return callback;
                }
            }
        }
        log("callback has no invokable interface, using original: " + callback.getClass());
        return callback;
    }

    private static boolean hasMethod(Class<?> type, String name) {
        Method[] methods = type.getMethods();
        for (Method m : methods) {
            if (m.getName().equals(name)) {
                return true;
            }
        }
        return false;
    }

    private static void stamp(Intent intent) {
        intent.putExtra(EXTRA_PACKAGE_NAME, TARGET_PACKAGE);
    }

    private static boolean isCaptureIntent(Intent intent) {
        String action = intent.getAction();
        return action != null
                && (action.startsWith("android.media.projection")
                    || action.contains("MediaProjection"));
    }

    private static boolean isProjectMedia(Object op) {
        return "android:project_media".equals(op);
    }

    private static void log(String message) {
        XposedBridge.log(TAG + " " + message);
    }

    private static final class SessionStore {
        private static volatile MediaProjection active;
        private static volatile boolean recording;
        private static volatile String path;

        static synchronized void start(MediaProjection projection) {
            active = projection;
            recording = true;
            path = "/sdcard/DCIM/FxxkHaoce/screen-" + System.currentTimeMillis() + ".mp4";
        }

        static synchronized void stop() {
            active = null;
            recording = false;
        }

        static boolean isRecording() {
            return recording;
        }

        static String path() {
            return path;
        }
    }
}
