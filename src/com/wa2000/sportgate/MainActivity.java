package com.wa2000.sportgate;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;

/**
 * 点图标 -> 往 /sdcard/Android/data/<pkg>/files/req 写模式 -> 守护(root)执行 gate.sh
 * -> 回写 res -> 这里读出来弹 Toast。
 */
public class MainActivity extends Activity {

    private static final long REMIND_MS = 90L * 60L * 1000L;
    private static final int REQ_REMIND = 1001;
    private static final long WAIT_MS = 30000L;

    private boolean isIn;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        isIn = getComponentName().getClassName().endsWith("InAlias");
        runWork(isIn ? "in" : "out");
    }

    private void runWork(final String mode) {
        new Thread(new Runnable() {
            @Override
            public void run() {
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
                        summarize(dir, "ERR:写请求失败 " + t);
                        post("写请求失败");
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
                    summarize(dir, "mode=" + mode + "\nline=" + line);
                }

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
        }).start();
    }

    private void summarize(File dir, String text) {
        try {
            FileWriter fw = new FileWriter(new File(dir, "app_debug.log"), false);
            fw.write(text + "\n");
            fw.close();
        } catch (Throwable ignored) {
        }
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