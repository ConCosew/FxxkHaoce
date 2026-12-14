package com.ysj.fxxk.haoce;

import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;

import java.util.List;

import de.robv.android.xposed.AndroidAppHelper;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Makes every "which package is in the foreground" read return this app.
 *
 * Verified against base.apk: the app uses only ActivityManager, never
 * UsageStatsManager.
 *  - getRunningTasks(int)            (classes3) top-of-list topActivity
 *  - getRunningAppProcesses()        (classes3/4) process with importance==100
 *  - getRunningServices(int)         (classes/3) service components
 *
 * After these hooks the app always observes itself on top, so a task switch
 * cannot be inferred from the foreground package.
 */
final class ForegroundPackageHook {
    private static final String TAG = "[FxxkHaoce][Foreground]";
    private static final String TARGET_PACKAGE = "app.haoce.com";

    private static final int IMPORTANCE_FOREGROUND = 100;
    private static final int IMPORTANCE_BACKGROUND = 400;

    private ForegroundPackageHook() {
    }

    static void install() {
        hookRunningTasks();
        hookRunningAppProcesses();
        hookRunningServices();
        log("installed");
    }

    /** Rewrite every task's top/base component to this app. */
    private static void hookRunningTasks() {
        try {
            XposedHelpers.findAndHookMethod(ActivityManager.class,
                    "getRunningTasks", int.class, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            Object result = param.getResult();
                            if (!(result instanceof List)) {
                                return;
                            }
                            ComponentName own = ownComponent();
                            if (own == null) {
                                return;
                            }
                            boolean changed = false;
                            for (Object task : (List<?>) result) {
                                if (task == null) {
                                    continue;
                                }
                                try {
                                    Object top = XposedHelpers.getObjectField(task, "topActivity");
                                    if (top instanceof ComponentName
                                            && TARGET_PACKAGE.equals(
                                                    ((ComponentName) top).getPackageName())) {
                                        continue;
                                    }
                                    XposedHelpers.setObjectField(task, "topActivity", own);
                                    XposedHelpers.setObjectField(task, "baseActivity", own);
                                    changed = true;
                                } catch (Throwable ignored) {
                                    // Field layout differs across versions; skip.
                                }
                            }
                            if (changed) {
                                log("getRunningTasks -> " + TARGET_PACKAGE);
                            }
                        }
                    });
            log("hook getRunningTasks ok");
        } catch (Throwable t) {
            log("hook getRunningTasks failed: " + t);
        }
    }

    /** This app is always IMPORTANCE_FOREGROUND; nobody else is. */
    private static void hookRunningAppProcesses() {
        try {
            XposedHelpers.findAndHookMethod(ActivityManager.class,
                    "getRunningAppProcesses", new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            Object result = param.getResult();
                            if (!(result instanceof List)) {
                                return;
                            }
                            for (Object proc : (List<?>) result) {
                                if (proc == null) {
                                    continue;
                                }
                                try {
                                    String name = (String) XposedHelpers.getObjectField(
                                            proc, "processName");
                                    boolean self = name != null
                                            && (name.equals(TARGET_PACKAGE)
                                                || name.startsWith(TARGET_PACKAGE + ":"));
                                    int imp = XposedHelpers.getIntField(proc, "importance");
                                    if (self) {
                                        if (imp != IMPORTANCE_FOREGROUND) {
                                            XposedHelpers.setIntField(proc, "importance",
                                                    IMPORTANCE_FOREGROUND);
                                        }
                                    } else if (imp == IMPORTANCE_FOREGROUND) {
                                        // Demote any other app that claims the foreground.
                                        XposedHelpers.setIntField(proc, "importance",
                                                IMPORTANCE_BACKGROUND);
                                    }
                                } catch (Throwable ignored) {
                                }
                            }
                        }
                    });
            log("hook getRunningAppProcesses ok");
        } catch (Throwable t) {
            log("hook getRunningAppProcesses failed: " + t);
        }
    }

    /** Report this app's own components for running-service queries. */
    private static void hookRunningServices() {
        try {
            XposedHelpers.findAndHookMethod(ActivityManager.class,
                    "getRunningServices", int.class, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            Object result = param.getResult();
                            if (!(result instanceof List)) {
                                return;
                            }
                            ComponentName own = ownComponent();
                            if (own == null) {
                                return;
                            }
                            for (Object svc : (List<?>) result) {
                                if (svc == null) {
                                    continue;
                                }
                                try {
                                    Object comp = XposedHelpers.getObjectField(svc, "service");
                                    if (comp instanceof ComponentName
                                            && !TARGET_PACKAGE.equals(
                                                    ((ComponentName) comp).getPackageName())) {
                                        XposedHelpers.setObjectField(svc, "service", own);
                                    }
                                } catch (Throwable ignored) {
                                }
                            }
                        }
                    });
            log("hook getRunningServices ok");
        } catch (Throwable t) {
            log("hook getRunningServices failed: " + t);
        }
    }

    /** A ComponentName whose package is this app (real launcher activity if possible). */
    private static ComponentName ownComponent() {
        try {
            Context ctx = AndroidAppHelper.currentApplication();
            if (ctx != null) {
                Intent launch = ctx.getPackageManager()
                        .getLaunchIntentForPackage(TARGET_PACKAGE);
                if (launch != null && launch.getComponent() != null) {
                    return launch.getComponent();
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            return new ComponentName(TARGET_PACKAGE, TARGET_PACKAGE + ".MainActivity");
        } catch (Throwable t) {
            return null;
        }
    }

    private static void log(String message) {
        XposedBridge.log(TAG + " " + message);
    }
}
