package com.ysj.fxxk.haoce;

import android.content.pm.PackageManager;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Installed in the SystemUI process (module scope must include
 * com.android.systemui).
 *
 * Android 14 single-app screen capture only lists an app as capturable when
 * that app declares the manifest property
 *   android.window.PROPERTY_SUPPORTS_SINGLE_APP_CAPTURE = true
 * HaoCe does not declare it, so SystemUI marks it "not supported". We make
 * PackageManager.getProperty() report true for HaoCe, which lets the consent
 * dialog offer it as a single-app capture target.
 */
final class SystemUIPropertyHook {
    private static final String TAG = "[FxxkHaoce][SysUI]";
    private static final String TARGET_PACKAGE = "app.haoce.com";
    private static final String PROP_SINGLE_APP =
            "android.window.PROPERTY_SUPPORTS_SINGLE_APP_CAPTURE";

    private SystemUIPropertyHook() {
    }

    static void install(ClassLoader classLoader) {
        hookGetProperty(classLoader);
        log("installed in SystemUI");
    }

    private static void hookGetProperty(ClassLoader classLoader) {
        // ApplicationPackageManager.getProperty(String, String)
        try {
            Class<?> apm = XposedHelpers.findClass(
                    "android.app.ApplicationPackageManager", classLoader);
            XposedHelpers.findAndHookMethod(apm, "getProperty",
                    String.class, String.class, new PropertyHook());
            log("hook ApplicationPackageManager.getProperty(String,String) ok");
        } catch (Throwable t) {
            log("hook getProperty(String,String) failed: " + t);
        }
        // getProperty(String, String, int) userId overload
        try {
            Class<?> apm = XposedHelpers.findClass(
                    "android.app.ApplicationPackageManager", classLoader);
            XposedHelpers.findAndHookMethod(apm, "getProperty",
                    String.class, String.class, int.class, new PropertyHook());
            log("hook ApplicationPackageManager.getProperty(String,String,int) ok");
        } catch (Throwable t) {
            log("hook getProperty(String,String,int) failed: " + t);
        }
    }

    private static final class PropertyHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (param.args == null || param.args.length < 2) {
                return;
            }
            Object name = param.args[0];
            Object pkg = param.args[1];
            if (!PROP_SINGLE_APP.equals(name) || !TARGET_PACKAGE.equals(pkg)) {
                return;
            }
            try {
                Class<?> propertyClass = PackageManager.Property.class;
                Object property = XposedHelpers.newInstance(propertyClass,
                        new Class<?>[]{String.class, String.class},
                        PROP_SINGLE_APP, "true");
                param.setResult(property);
                log("spoofed PROPERTY_SUPPORTS_SINGLE_APP_CAPTURE=true for " + TARGET_PACKAGE);
            } catch (Throwable t) {
                log("spoof property failed: " + t);
            }
        }
    }

    private static void log(String message) {
        XposedBridge.log(TAG + " " + message);
    }
}
