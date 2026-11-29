package com.wa2000.sportgate;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import java.io.File;
import java.io.FileWriter;

/**
 * 90 分钟提醒。优先走 Shizuku，没有 Shizuku 就退回守护通道。
 */
public class ReminderReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(final Context context, Intent intent) {
        final PendingResult pending = goAsync();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    if (ShizukuRunner.ready() && ShizukuRunner.exec(context, "remind") != null) {
                        return;
                    }
                    File dir = context.getExternalFilesDir(null);
                    if (dir == null) {
                        return;
                    }
                    dir.mkdirs();
                    FileWriter fw = new FileWriter(new File(dir, "req"), false);
                    fw.write("remind");
                    fw.close();
                } catch (Throwable ignored) {
                } finally {
                    try {
                        pending.finish();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }).start();
    }
}