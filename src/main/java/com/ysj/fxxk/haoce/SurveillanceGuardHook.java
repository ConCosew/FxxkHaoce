package com.ysj.fxxk.haoce;

import android.graphics.Bitmap;

import java.util.ArrayList;
import java.util.List;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Blocks the remaining observation channels. Every hook point below is backed
 * by a concrete reference found in base.apk (see report):
 *
 *  - FloatingWindowAccessibilityService.onAccessibilityEvent / getWindows
 *  - android.view.PixelCopy.request (captures window pixels directly)
 *  - android.media.AudioRecord.startRecording / read (evidence mic audio)
 *  - android.hardware.Camera.open (legacy camera API)
 *  - android.location.LocationManager.requestLocationUpdates / getLastKnownLocation
 *  - android.content.ClipboardManager.getPrimaryClip
 *  - android.hardware.SensorManager.registerListener
 *  - android.telephony.TelephonyManager.getDeviceId / getImei / getSubscriberId
 *  - com.vip.record.Record.shotScreen() / shotScreenCamera()
 *
 * Native side: none of the app's .so files export Java_ JNI entry points that
 * perform capture (only libuts-runtime regex and libdcblur blur do). So there is
 * no native hook to write; blocking the Java entry points is sufficient.
 */
final class SurveillanceGuardHook {
    private static final String TAG = "[FxxkHaoce][Guard]";
    private static final String FAKE_ID = "000000000000000";

    private SurveillanceGuardHook() {
    }

    static void install(ClassLoader classLoader) {
        blockAccessibility();
        blockPixelCopy();
        blockAudio();
        blockCamera();
        blockLocation();
        blockClipboard();
        blockSensors();
        fakeTelephony();
        blockRecordShots(classLoader);
        log("installed");
    }

    /** Accessibility can observe every text/click; feed it nothing. */
    private static void blockAccessibility() {
        try {
            Class<?> svc = XposedHelpers.findClass(
                    "android.accessibilityservice.AccessibilityService", null);
            Class<?> evt = XposedHelpers.findClass(
                    "android.view.accessibility.AccessibilityEvent", null);
            XposedHelpers.findAndHookMethod(svc, "onAccessibilityEvent", evt,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            param.setResult(null);
                        }
                    });
            XposedHelpers.findAndHookMethod(svc, "getWindows", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(new ArrayList<Object>());
                }
            });
            log("accessibility events/windows blocked");
        } catch (Throwable t) {
            log("blockAccessibility failed: " + t);
        }
    }

    /**
     * PixelCopy grabs raw window pixels. We deliver an all-black bitmap and a
     * success callback so callers that wait on the listener keep working.
     */
    private static void blockPixelCopy() {
        XC_MethodHook hook = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                Bitmap bmp = null;
                Object listener = null;
                if (param.args != null) {
                    for (Object a : param.args) {
                        if (a instanceof Bitmap) {
                            bmp = (Bitmap) a;
                        } else if (a != null && a.getClass().getName()
                                .contains("OnPixelCopyFinishedListener")) {
                            listener = a;
                        }
                    }
                }
                if (bmp != null) {
                    try {
                        bmp.eraseColor(0);
                    } catch (Throwable ignored) {
                    }
                }
                if (listener != null) {
                    try {
                        XposedHelpers.callMethod(listener, "onPixelCopyFinished", 0);
                    } catch (Throwable ignored) {
                    }
                }
                param.setResult(null);
                log("PixelCopy.request suppressed");
            }
        };
        try {
            Class<?> pc = XposedHelpers.findClass("android.view.PixelCopy", null);
            Class<?> win = XposedHelpers.findClass("android.view.Window", null);
            Class<?> rect = XposedHelpers.findClass("android.graphics.Rect", null);
            Class<?> surf = XposedHelpers.findClass("android.view.Surface", null);
            Class<?> lsn = XposedHelpers.findClass(
                    "android.view.PixelCopy$OnPixelCopyFinishedListener", null);
            Class<?> hnd = XposedHelpers.findClass("android.os.Handler", null);
            XposedHelpers.findAndHookMethod(pc, "request",
                    win, rect, Bitmap.class, lsn, hnd, hook);
            log("hook PixelCopy.request(Window,...) ok");
            try {
                XposedHelpers.findAndHookMethod(pc, "request",
                        surf, rect, Bitmap.class, lsn, hnd, hook);
                log("hook PixelCopy.request(Surface,...) ok");
            } catch (Throwable ignored) {
                // Surface overload only exists on API 26+.
            }
        } catch (Throwable t) {
            log("blockPixelCopy failed: " + t);
        }
    }

    /** Microphone: keep the API callable but deliver silence. */
    private static void blockAudio() {
        try {
            Class<?> ar = XposedHelpers.findClass("android.media.AudioRecord", null);
            XposedHelpers.findAndHookMethod(ar, "startRecording", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(0); // SUCCESS, but nothing is captured
                    log("AudioRecord.startRecording suppressed");
                }
            });
            XC_MethodHook readHook = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    Object buf = param.args[0];
                    int off = (Integer) param.args[1];
                    int len = (Integer) param.args[2];
                    try {
                        if (buf instanceof byte[]) {
                            java.util.Arrays.fill((byte[]) buf, off, off + len, (byte) 0);
                        } else if (buf instanceof short[]) {
                            java.util.Arrays.fill((short[]) buf, off, off + len, (short) 0);
                        }
                    } catch (Throwable ignored) {
                    }
                    param.setResult(len);
                }
            };
            try {
                XposedHelpers.findAndHookMethod(ar, "read", byte[].class, int.class, int.class,
                        readHook);
            } catch (Throwable ignored) {
            }
            try {
                XposedHelpers.findAndHookMethod(ar, "read", short[].class, int.class, int.class,
                        readHook);
            } catch (Throwable ignored) {
            }
            log("AudioRecord.read returns silence");
        } catch (Throwable t) {
            log("blockAudio failed: " + t);
        }
    }

    /** Legacy camera API: no preview frames for the app. */
    private static void blockCamera() {
        try {
            Class<?> cam = XposedHelpers.findClass("android.hardware.Camera", null);
            XC_MethodHook hook = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(null);
                    log("Camera.open suppressed");
                }
            };
            try {
                XposedHelpers.findAndHookMethod(cam, "open", hook);
            } catch (Throwable ignored) {
            }
            try {
                XposedHelpers.findAndHookMethod(cam, "open", int.class, hook);
            } catch (Throwable ignored) {
            }
        } catch (Throwable t) {
            log("blockCamera failed: " + t);
        }
    }

    private static void blockLocation() {
        try {
            Class<?> lm = XposedHelpers.findClass("android.location.LocationManager", null);
            Class<?> ll = XposedHelpers.findClass("android.location.LocationListener", null);
            XC_MethodHook noop = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(null);
                }
            };
            try {
                XposedHelpers.findAndHookMethod(lm, "requestLocationUpdates",
                        String.class, long.class, float.class, ll, noop);
            } catch (Throwable ignored) {
            }
            try {
                XposedHelpers.findAndHookMethod(lm, "requestLocationUpdates",
                        String.class, long.class, float.class, ll,
                        XposedHelpers.findClass("android.os.Looper", null), noop);
            } catch (Throwable ignored) {
            }
            try {
                XposedHelpers.findAndHookMethod(lm, "getLastKnownLocation",
                        String.class, noop);
            } catch (Throwable ignored) {
            }
            log("location requests suppressed");
        } catch (Throwable t) {
            log("blockLocation failed: " + t);
        }
    }

    private static void blockClipboard() {
        try {
            Class<?> cm = XposedHelpers.findClass("android.content.ClipboardManager", null);
            XposedHelpers.findAndHookMethod(cm, "getPrimaryClip", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(null);
                    log("clipboard read suppressed");
                }
            });
        } catch (Throwable t) {
            log("blockClipboard failed: " + t);
        }
    }

    private static void blockSensors() {
        try {
            Class<?> sm = XposedHelpers.findClass("android.hardware.SensorManager", null);
            Class<?> sel = XposedHelpers.findClass(
                    "android.hardware.SensorEventListener", null);
            Class<?> sensor = XposedHelpers.findClass("android.hardware.Sensor", null);
            XC_MethodHook noop = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(Boolean.FALSE);
                }
            };
            try {
                XposedHelpers.findAndHookMethod(sm, "registerListener",
                        sel, sensor, int.class, noop);
            } catch (Throwable ignored) {
            }
            try {
                XposedHelpers.findAndHookMethod(sm, "registerListener",
                        sel, sensor, int.class, XposedHelpers.findClass("android.os.Handler", null),
                        noop);
            } catch (Throwable ignored) {
            }
            log("sensor listeners blocked");
        } catch (Throwable t) {
            log("blockSensors failed: " + t);
        }
    }

    private static void fakeTelephony() {
        try {
            Class<?> tm = XposedHelpers.findClass("android.telephony.TelephonyManager", null);
            XC_MethodHook fake = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(FAKE_ID);
                }
            };
            for (String m : new String[]{"getDeviceId", "getImei", "getSubscriberId",
                    "getMeid", "getSimSerialNumber"}) {
                try {
                    XposedHelpers.findAndHookMethod(tm, m, fake);
                } catch (Throwable ignored) {
                }
                try {
                    XposedHelpers.findAndHookMethod(tm, m, int.class, fake);
                } catch (Throwable ignored) {
                }
            }
            log("telephony identifiers faked");
        } catch (Throwable t) {
            log("fakeTelephony failed: " + t);
        }
    }

    /** The parameterless screenshot entry points were the uncovered ones. */
    private static void blockRecordShots(ClassLoader classLoader) {
        try {
            Class<?> record = XposedHelpers.findClass("com.vip.record.Record", classLoader);
            XC_MethodHook noop = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(null);
                    log("Record." + param.method.getName() + " suppressed");
                }
            };
            for (String m : new String[]{"shotScreen", "shotScreenCamera"}) {
                try {
                    XposedHelpers.findAndHookMethod(record, m, noop);
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable t) {
            log("blockRecordShots failed: " + t);
        }
    }

    private static void log(String message) {
        XposedBridge.log(TAG + " " + message);
    }
}
