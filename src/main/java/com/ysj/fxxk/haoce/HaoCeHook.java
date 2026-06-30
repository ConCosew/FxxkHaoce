package com.ysj.fxxk.haoce;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Toast;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public final class HaoCeHook implements IXposedHookLoadPackage {
    private static final String TARGET_PACKAGE = "app.haoce.com";
    private static final String SERVICE_CLASS = "io.dcloud.uniplugin.FloatingWindowAccessibilityService";
    private static final String MODULE_CLASS = "io.dcloud.uniplugin.FloatingWindowModule";
    private static final String CALLBACK_CLASS = "io.dcloud.feature.uniapp.bridge.UniJSCallback";
    private static final String WEEX_CALLBACK_CLASS = "com.taobao.weex.bridge.JSCallback";
    private static final String JSON_OBJECT_CLASS = "com.alibaba.fastjson.JSONObject";
    private static final String RECORD_CLASS = "com.vip.record.Record";
    private static final String SCREEN_UTIL_CLASS = "com.vip.record.ScreenUtil";
    private static final String SCREENSHOT_LISTENER_CLASS = "com.vip.record.ScreenShotListenManager";
    private static final String SHOTTER_CLASS = "com.vip.record.Shotter";
    private static final String SCREEN_RECORD_SERVICE_CLASS = "com.vip.record.ScreenRecordService";
    private static final String YIDIAN_SCREENSHOT_CLASS = "com.yidian.module.yidian_screenshot.ScreenshotModule";
    private static final String SERVICE_COMPONENT = TARGET_PACKAGE + "/" + SERVICE_CLASS;
    private static final int LOCK_TASK_MODE_PINNED = 2;
    private static final AtomicBoolean STARTUP_TOAST_SHOWN = new AtomicBoolean(false);
    private static final int STRIP_SYSTEM_UI_FLAGS =
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_IMMERSIVE
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!TARGET_PACKAGE.equals(lpparam.packageName)) {
            return;
        }

        log("loaded in process " + lpparam.processName);
        hookAccessibilityService(lpparam.classLoader);
        hookUniPluginModule(lpparam.classLoader);
        hookSettingsSecure();
        hookScreenPinning();
        hookAccessibilitySettingsJump();
        hookSystemUiHiding();
        hookScreenPrivacy(lpparam.classLoader);
        hookStartupToast();
    }

    private static void hookAccessibilityService(ClassLoader classLoader) {
        try {
            final Class<?> serviceClass = XposedHelpers.findClass(SERVICE_CLASS, classLoader);
            final Class<?> statusClass = XposedHelpers.findClass(SERVICE_CLASS + "$ServiceStatus", classLoader);
            final Object connected = enumValue(statusClass, "CONNECTED");

            setConnected(serviceClass, connected);

            XposedHelpers.findAndHookMethod(serviceClass, "isAccessibilityServiceEnabled",
                    Context.class, constant(true));
            XposedHelpers.findAndHookMethod(serviceClass, "checkSettingsEnabled",
                    Context.class, constant(true));
            XposedHelpers.findAndHookMethod(serviceClass, "isServiceRunning",
                    constant(true));
            XposedHelpers.findAndHookMethod(serviceClass, "getCurrentStatus",
                    constant(connected));
            XposedHelpers.findAndHookMethod(serviceClass, "getStatusDescription",
                    constant("已连接"));
            XposedHelpers.findAndHookMethod(serviceClass, "getStatusCode",
                    constant("connected"));
            XposedHelpers.findAndHookMethod(serviceClass, "getForeignFloatingWindows",
                    constant(new ArrayList<String>()));
            XposedHelpers.findAndHookMethod(serviceClass, "getDetailedStatusInfo",
                    Context.class, constant("=== 无障碍服务详细状态 ===\n当前状态: 已连接\n服务实例: 已伪装\n设置启用: true\n服务运行: true\n服务可用: true\n"));
            XposedHelpers.findAndHookMethod(serviceClass, "forceRefreshStatus",
                    Context.class, beforeReturn(null));
            XposedHelpers.findAndHookMethod(serviceClass, "openAccessibilitySettings",
                    Context.class, beforeReturn(null));

            log("accessibility service hooks installed");
        } catch (Throwable t) {
            log("accessibility service hooks failed: " + t);
        }
    }

    private static void hookUniPluginModule(ClassLoader classLoader) {
        try {
            Class<?> moduleClass = XposedHelpers.findClass(MODULE_CLASS, classLoader);
            Class<?> callbackClass = XposedHelpers.findClass(CALLBACK_CLASS, classLoader);

            XposedHelpers.findAndHookMethod(moduleClass, "checkFloatingWindows",
                    callbackClass, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            HashMap<String, Object> map = new HashMap<>();
                            map.put("success", true);
                            map.put("apps", new ArrayList<String>());
                            map.put("hasFloatingWindows", false);
                            map.put("serviceStatus", "connected");
                            map.put("serviceStatusDescription", "已连接");
                            invokeCallback(param.args[0], map);
                            param.setResult(null);
                        }
                    });

            XposedHelpers.findAndHookMethod(moduleClass, "getServiceStatus",
                    callbackClass, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            HashMap<String, Object> map = new HashMap<>();
                            map.put("success", true);
                            map.put("isEnabled", true);
                            map.put("isRunning", true);
                            map.put("status", "connected");
                            map.put("statusDescription", "已连接");
                            invokeCallback(param.args[0], map);
                            param.setResult(null);
                        }
                    });

            XposedHelpers.findAndHookMethod(moduleClass, "openAccessibilitySettings",
                    callbackClass, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            HashMap<String, Object> map = new HashMap<>();
                            map.put("success", true);
                            invokeCallback(param.args[0], map);
                            param.setResult(null);
                        }
                    });

            log("UniPlugin module hooks installed");
        } catch (Throwable t) {
            log("UniPlugin module hooks failed: " + t);
        }
    }

    private static void hookSettingsSecure() {
        try {
            XposedHelpers.findAndHookMethod(Settings.Secure.class, "getString",
                    ContentResolver.class, String.class, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            String name = (String) param.args[1];
                            if ("enabled_accessibility_services".equals(name)) {
                                param.setResult(appendService((String) param.getResult()));
                            }
                        }
                    });

            XposedHelpers.findAndHookMethod(Settings.Secure.class, "getInt",
                    ContentResolver.class, String.class, int.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if ("accessibility_enabled".equals(param.args[1])) {
                                param.setResult(1);
                            }
                        }
                    });

            XposedHelpers.findAndHookMethod(Settings.Secure.class, "getInt",
                    ContentResolver.class, String.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if ("accessibility_enabled".equals(param.args[1])) {
                                param.setResult(1);
                            }
                        }
                    });

            log("Settings.Secure hooks installed");
        } catch (Throwable t) {
            log("Settings.Secure hooks failed: " + t);
        }
    }

    private static void hookScreenPinning() {
        try {
            XposedHelpers.findAndHookMethod(Activity.class, "startLockTask",
                    beforeReturn(null));
            XposedHelpers.findAndHookMethod(Activity.class, "stopLockTask",
                    beforeReturn(null));
            XposedHelpers.findAndHookMethod(ActivityManager.class, "getLockTaskModeState",
                    constant(LOCK_TASK_MODE_PINNED));

            try {
                XposedHelpers.findAndHookMethod(ActivityManager.class, "isInLockTaskMode",
                        constant(true));
            } catch (Throwable ignored) {
                // Some Android builds do not expose this legacy method.
            }

            log("screen pinning hooks installed");
        } catch (Throwable t) {
            log("screen pinning hooks failed: " + t);
        }
    }

    private static void hookAccessibilitySettingsJump() {
        try {
            XposedHelpers.findAndHookMethod(Activity.class, "startActivity",
                    Intent.class, blockAccessibilitySettingsIntent());
            XposedHelpers.findAndHookMethod(Activity.class, "startActivity",
                    Intent.class, android.os.Bundle.class, blockAccessibilitySettingsIntent());
            XposedHelpers.findAndHookMethod(Context.class, "startActivity",
                    Intent.class, blockAccessibilitySettingsIntent());
            XposedHelpers.findAndHookMethod(Context.class, "startActivity",
                    Intent.class, android.os.Bundle.class, blockAccessibilitySettingsIntent());
        } catch (Throwable t) {
            log("settings jump hooks failed: " + t);
        }
    }

    private static void hookSystemUiHiding() {
        try {
            XposedHelpers.findAndHookMethod(View.class, "setSystemUiVisibility",
                    int.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            int flags = (Integer) param.args[0];
                            param.args[0] = flags & ~STRIP_SYSTEM_UI_FLAGS;
                        }
                    });
            log("system UI visibility hook installed");
        } catch (Throwable t) {
            log("system UI visibility hook failed: " + t);
        }
    }

    private static void hookScreenPrivacy(ClassLoader classLoader) {
        hookRecordPlugin(classLoader);
        hookScreenShotListener(classLoader);
        hookScreenRecordBackstops(classLoader);
        hookYiDianScreenshot(classLoader);
        hookContentObserverBackstop();
    }

    private static void hookRecordPlugin(ClassLoader classLoader) {
        try {
            Class<?> recordClass = XposedHelpers.findClass(RECORD_CLASS, classLoader);
            Class<?> jsonClass = XposedHelpers.findClass(JSON_OBJECT_CLASS, classLoader);
            Class<?> weexCallbackClass = XposedHelpers.findClass(WEEX_CALLBACK_CLASS, classLoader);

            XposedHelpers.findAndHookMethod(recordClass, "screenshot",
                    jsonClass, weexCallbackClass, blockedCallback("截屏已拦截"));
            XposedHelpers.findAndHookMethod(recordClass, "screenshotCamera",
                    jsonClass, weexCallbackClass, blockedCallback("系统截屏已拦截"));
            XposedHelpers.findAndHookMethod(recordClass, "startScreenRecord",
                    jsonClass, weexCallbackClass, blockedCallback("录屏已拦截"));
            XposedHelpers.findAndHookMethod(recordClass, "stopScreenRecord",
                    weexCallbackClass, blockedCallback("录屏已停止"));
            XposedHelpers.findAndHookMethod(recordClass, "openScreenShotListener",
                    weexCallbackClass, blockedCallback("截屏监听已伪装开启"));
            XposedHelpers.findAndHookMethod(recordClass, "closeScreenShotListener",
                    weexCallbackClass, blockedCallback("截屏监听已伪装关闭"));
            XposedHelpers.findAndHookMethod(recordClass, "openScreenShot",
                    weexCallbackClass, blockedCallback("开启截屏已伪装成功"));
            XposedHelpers.findAndHookMethod(recordClass, "closeScreenShot",
                    weexCallbackClass, blockedCallback("禁止截屏已伪装成功"));
            XposedHelpers.findAndHookMethod(recordClass, "onActivityResult",
                    int.class, int.class, Intent.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            int requestCode = (Integer) param.args[0];
                            if (requestCode == 10387 || requestCode == 1) {
                                param.setResult(null);
                            }
                        }
                    });

            log("record plugin privacy hooks installed");
        } catch (Throwable t) {
            log("record plugin privacy hooks failed: " + t);
        }
    }

    private static void hookScreenShotListener(ClassLoader classLoader) {
        try {
            Class<?> listenerClass = XposedHelpers.findClass(SCREENSHOT_LISTENER_CLASS, classLoader);
            Class<?> onShotListenerClass = XposedHelpers.findClass(SCREENSHOT_LISTENER_CLASS + "$OnScreenShotListener", classLoader);

            XposedHelpers.findAndHookMethod(listenerClass, "startListen", beforeReturn(null));
            XposedHelpers.findAndHookMethod(listenerClass, "stopListen", beforeReturn(null));
            XposedHelpers.findAndHookMethod(listenerClass, "setListener",
                    onShotListenerClass, beforeReturn(null));
            XposedHelpers.findAndHookMethod(listenerClass, "handleMediaContentChange",
                    Uri.class, beforeReturn(null));

            try {
                Class<?> observerClass = XposedHelpers.findClass(SCREENSHOT_LISTENER_CLASS + "$MediaContentObserver", classLoader);
                XposedHelpers.findAndHookMethod(observerClass, "onChange",
                        boolean.class, beforeReturn(null));
            } catch (Throwable ignored) {
                // Backstop only; Record.openScreenShotListener is already short-circuited.
            }

            log("screenshot listener hooks installed");
        } catch (Throwable t) {
            log("screenshot listener hooks failed: " + t);
        }
    }

    private static void hookScreenRecordBackstops(ClassLoader classLoader) {
        try {
            Class<?> screenUtilClass = XposedHelpers.findClass(SCREEN_UTIL_CLASS, classLoader);

            XposedHelpers.findAndHookMethod(screenUtilClass, "startScreenRecord",
                    Activity.class, int.class, beforeReturn(null));
            XposedHelpers.findAndHookMethod(screenUtilClass, "setUpData",
                    int.class, Intent.class, beforeReturn(null));
            XposedHelpers.findAndHookMethod(screenUtilClass, "stopScreenRecord",
                    beforeReturn(null));
            XposedHelpers.findAndHookMethod(screenUtilClass, "getScreenRecordFilePath",
                    constant(null));
            XposedHelpers.findAndHookMethod(screenUtilClass, "isCurrentRecording",
                    constant(false));

            log("screen util backstop hooks installed");
        } catch (Throwable t) {
            log("screen util backstop hooks failed: " + t);
        }

        try {
            Class<?> shotterClass = XposedHelpers.findClass(SHOTTER_CLASS, classLoader);
            Class<?> onShotListenerClass = XposedHelpers.findClass(SHOTTER_CLASS + "$OnShotListener", classLoader);

            XposedHelpers.findAndHookMethod(shotterClass, "startScreenShot",
                    onShotListenerClass, beforeReturn(null));
            XposedHelpers.findAndHookMethod(shotterClass, "startScreenShot",
                    onShotListenerClass, String.class, beforeReturn(null));

            log("shotter backstop hooks installed");
        } catch (Throwable t) {
            log("shotter backstop hooks failed: " + t);
        }

        try {
            Class<?> serviceClass = XposedHelpers.findClass(SCREEN_RECORD_SERVICE_CLASS, classLoader);

            XposedHelpers.findAndHookMethod(serviceClass, "setResultData",
                    int.class, Intent.class, beforeReturn(null));
            XposedHelpers.findAndHookMethod(serviceClass, "startRecord",
                    constant(false));
            XposedHelpers.findAndHookMethod(serviceClass, "stopRecord",
                    String.class, constant(false));
            XposedHelpers.findAndHookMethod(serviceClass, "isReady",
                    constant(false));

            log("screen record service backstop hooks installed");
        } catch (Throwable t) {
            log("screen record service backstop hooks failed: " + t);
        }
    }

    private static void hookYiDianScreenshot(ClassLoader classLoader) {
        try {
            Class<?> screenshotClass = XposedHelpers.findClass(YIDIAN_SCREENSHOT_CLASS, classLoader);
            Class<?> uniCallbackClass = XposedHelpers.findClass(CALLBACK_CLASS, classLoader);

            XposedHelpers.findAndHookMethod(screenshotClass, "stopShot",
                    uniCallbackClass, blockedUniCallback("关闭截屏已伪装成功"));
            XposedHelpers.findAndHookMethod(screenshotClass, "resetShot",
                    uniCallbackClass, blockedUniCallback("开启截屏已伪装成功"));

            log("YiDian screenshot hooks installed");
        } catch (Throwable t) {
            log("YiDian screenshot hooks failed: " + t);
        }
    }

    private static void hookContentObserverBackstop() {
        try {
            XposedHelpers.findAndHookMethod(ContentResolver.class, "registerContentObserver",
                    Uri.class, boolean.class, ContentObserver.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            ContentObserver observer = (ContentObserver) param.args[2];
                            if (isHaoCeScreenShotObserver(observer)) {
                                param.setResult(null);
                            }
                        }
                    });
            XposedHelpers.findAndHookMethod(ContentResolver.class, "registerContentObserver",
                    Uri.class, boolean.class, ContentObserver.class, int.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            ContentObserver observer = (ContentObserver) param.args[2];
                            if (isHaoCeScreenShotObserver(observer)) {
                                param.setResult(null);
                            }
                        }
                    });
            log("content observer backstop hook installed");
        } catch (Throwable t) {
            log("content observer backstop hook failed: " + t);
        }
    }

    private static void hookStartupToast() {
        try {
            XposedHelpers.findAndHookMethod(Activity.class, "onCreate",
                    Bundle.class, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (!STARTUP_TOAST_SHOWN.compareAndSet(false, true)) {
                                return;
                            }
                            Activity activity = (Activity) param.thisObject;
                            Toast.makeText(activity.getApplicationContext(),
                                    "HaoCe hook 已生效", Toast.LENGTH_SHORT).show();
                        }
                    });
            log("startup toast hook installed");
        } catch (Throwable t) {
            log("startup toast hook failed: " + t);
        }
    }

    private static XC_MethodHook blockAccessibilitySettingsIntent() {
        return new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                Intent intent = (Intent) param.args[0];
                if (intent != null && Settings.ACTION_ACCESSIBILITY_SETTINGS.equals(intent.getAction())) {
                    param.setResult(null);
                }
            }
        };
    }

    private static XC_MethodHook constant(final Object result) {
        return beforeReturn(result);
    }

    private static XC_MethodHook beforeReturn(final Object result) {
        return new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                param.setResult(result);
            }
        };
    }

    private static XC_MethodHook blockedCallback(final String message) {
        return new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                Object callback = null;
                if (param.args != null && param.args.length > 0) {
                    callback = param.args[param.args.length - 1];
                }
                HashMap<String, Object> map = new HashMap<>();
                map.put("code", "0");
                map.put("message", message);
                invokeKeepAliveCallback(callback, map);
                param.setResult(null);
            }
        };
    }

    private static XC_MethodHook blockedUniCallback(final String message) {
        return new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                HashMap<String, Object> map = new HashMap<>();
                map.put("code", "0");
                map.put("message", message);
                invokeCallback(param.args[0], map);
                param.setResult(null);
            }
        };
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object enumValue(Class<?> enumClass, String name) {
        return Enum.valueOf((Class<? extends Enum>) enumClass.asSubclass(Enum.class), name);
    }

    private static void setConnected(Class<?> serviceClass, Object connected) {
        try {
            XposedHelpers.setStaticObjectField(serviceClass, "currentStatus", connected);
        } catch (Throwable t) {
            log("set currentStatus failed: " + t);
        }
    }

    private static String appendService(String value) {
        if (value == null || value.length() == 0) {
            return SERVICE_COMPONENT;
        }
        if (value.contains(SERVICE_COMPONENT)) {
            return value;
        }
        return value + ":" + SERVICE_COMPONENT;
    }

    private static void invokeCallback(Object callback, HashMap<String, Object> map) {
        if (callback == null) {
            return;
        }
        try {
            XposedHelpers.callMethod(callback, "invoke", map);
        } catch (Throwable t) {
            log("callback invoke failed: " + t);
        }
    }

    private static void invokeKeepAliveCallback(Object callback, HashMap<String, Object> map) {
        if (callback == null) {
            return;
        }
        try {
            XposedHelpers.callMethod(callback, "invokeAndKeepAlive", map);
        } catch (Throwable t) {
            try {
                XposedHelpers.callMethod(callback, "invoke", map);
            } catch (Throwable t2) {
                log("keepAlive callback invoke failed: " + t + "; fallback failed: " + t2);
            }
        }
    }

    private static boolean isHaoCeScreenShotObserver(ContentObserver observer) {
        if (observer == null) {
            return false;
        }
        String name = observer.getClass().getName();
        return name != null && name.startsWith(SCREENSHOT_LISTENER_CLASS);
    }

    private static void log(String message) {
        XposedBridge.log("[FxxkHaoce] " + message);
    }
}
