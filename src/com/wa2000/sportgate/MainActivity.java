package com.wa2000.sportgate;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;

import rikka.shizuku.Shizuku;

/**
 * 点图标后的执行分派：
 *
 *   方案一（推荐）Shizuku 直连：APK 通过 Shizuku 以 shell 身份当场执行 gate.sh，
 *                            执行完即结束，零常驻、不需要守护。
 *   方案二        root 守护：往 req 文件写模式，常驻守护读到后执行 gate.sh，
 *                            结果回写 res。
 *
 * 自动判定：Shizuku 可用就走方案一，不可用自动退回方案二。
 */
public class MainActivity extends Activity {

    private static final long REMIND_MS = 90L * 60L * 1000L;
    private static final int REQ_REMIND = 1001;
    private static final long WAIT_MS = 30000L;
    private static final int SHIZUKU_REQ = 2001;

    private boolean isIn;
    private String pendingMode;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        isIn = getComponentName().getClassName().endsWith("InAlias");
        hookShizukuPermission();
        final String mode = isIn ? "in" : "out";
        new Thread(new Runnable() {
            @Override
            public void run() {
                dispatch(mode);
            }
        }).start();
    }

    /** 用户点 Shizuku 授权弹窗后，回到这里继续执行 */
    private void hookShizukuPermission() {
        try {
            Shizuku.addRequestPermissionResultListener(new Shizuku.OnRequestPermissionResultListener() {
                @Override
                public void onRequestPermissionResult(int requestCode, int grantResult) {
                    if (requestCode != SHIZUKU_REQ) {
                        return;
                    }
                    final String mode = pendingMode;
                    pendingMode = null;
                    if (grantResult == PackageManager.PERMISSION_GRANTED && mode != null) {
                        new Thread(new Runnable() {
                            @Override
                            public void run() {
                                dispatch(mode);
                            }
                        }).start();
                    } else {
                        new Thread(new Runnable() {
                            @Override
                            public void run() {
                                runDaemon(isIn ? "in" : "out");
                            }
                        }).start();
                    }
                }
            });
        } catch (Throwable ignored) {
        }
    }

    /** 主分派：Shizuku 优先，失败或不可用则退回守护 */
    private void dispatch(final String mode) {
        boolean alive = ShizukuRunner.binderAlive();
        boolean mgr = hasShizukuManager();
        int perm = -1;
        try {
            perm = Shizuku.checkSelfPermission();
        } catch (Throwable ignored) {
        }
        ShizukuRunner.debug(this, "binder=" + alive + " manager=" + mgr + " perm=" + perm
                + " ready=" + ShizukuRunner.ready());
        if (!alive && mgr) {
            // ShizukuProvider 的 binder 是异步交换的，首次点击给它一点时间
            alive = waitBinder(2500);
        }
        if (alive) {
            if (ShizukuRunner.ready()) {
                String result = ShizukuRunner.exec(this, mode);
                if (result != null) {
                    finishWith(mode, result);
                    return;
                }
            } else {
                pendingMode = mode;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            Shizuku.requestPermission(SHIZUKU_REQ);
                        } catch (Throwable t) {
                            pendingMode = null;
                            post("Shizuku 授权请求失败，改用守护通道");
                            new Thread(new Runnable() {
                                @Override
                                public void run() {
                                    runDaemon(mode);
                                }
                            }).start();
                        }
                    }
                });
                return;
            }
        }
        runDaemon(mode);
    }

    private boolean hasShizukuManager() {
        try {
            getPackageManager().getPackageInfo("moe.shizuku.privileged.api", 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 等 binder 到位：ShizukuProvider 是异步交换 binder 的 */
    private boolean waitBinder(long timeoutMs) {
        long t0 = System.currentTimeMillis();
        while (System.currentTimeMillis() - t0 < timeoutMs) {
            if (ShizukuRunner.binderAlive()) {
                return true;
            }
            try {
                Thread.sleep(120);
            } catch (InterruptedException ignored) {
            }
        }
        return ShizukuRunner.binderAlive();
    }

    /** 方案二：写 req 等守护回 res */
    private void runDaemon(final String mode) {
        String summary;
        File dir = getExternalFilesDir(null);
        if (dir == null) {
            summary = "拿不到存储目录";
        } else {
            dir.mkdirs();
            File req = new File(dir, "req");
            File res = new File(dir, "res");
            try {
                res.delete();
            } catch (Throwable ignored) {
            }
            try {
                FileWriter fw = new FileWriter(req, false);
                fw.write(mode);
                fw.close();
            } catch (Throwable t) {
                ShizukuRunner.debug(this, "写请求失败 " + t);
                finishWith(mode, "写请求失败");
                return;
            }

            String line = null;
            long t0 = System.currentTimeMillis();
            while (System.currentTimeMillis() - t0 < WAIT_MS) {
                if (res.exists() && res.length() > 0) {
                    try {
                        BufferedReader r = new BufferedReader(new FileReader(res));
                        line = r.readLine();
                        r.close();
                    } catch (Throwable ignored) {
                    }
                    break;
                }
                try {
                    Thread.sleep(300);
                } catch (InterruptedException ignored) {
                }
            }
            try {
                res.delete();
            } catch (Throwable ignored) {
            }
            try {
                req.delete();
            } catch (Throwable ignored) {
            }

            if (line == null) {
                summary = "守护没在跑（或超时）";
            } else if (line.startsWith("RESULT:")) {
                summary = line.substring("RESULT:".length()).trim();
            } else {
                summary = line;
            }
            ShizukuRunner.debug(this, "daemon mode=" + mode + "\nline=" + line);
        }
        finishWith(mode, summary);
    }

    private void finishWith(String mode, String summary) {
        try {
            if (isIn) {
                setReminder();
            } else {
                cancelReminder();
            }
        } catch (Throwable ignored) {
        }
        post(summary);
    }

    private void post(final String msg) {
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show();
                finish();
            }
        });
    }

    private PendingIntent reminderIntent() {
        Intent i = new Intent(this, ReminderReceiver.class);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(this, REQ_REMIND, i, flags);
    }

    private void setReminder() {
        AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
        if (am == null) {
            return;
        }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,
                System.currentTimeMillis() + REMIND_MS, reminderIntent());
    }

    private void cancelReminder() {
        AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
        if (am == null) {
            return;
        }
        am.cancel(reminderIntent());
    }
}