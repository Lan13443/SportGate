package com.wa2000.sportgate;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import java.io.File;
import java.io.FileWriter;

public class ReminderReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        File dir = context.getExternalFilesDir(null);
        if (dir == null) {
            return;
        }
        dir.mkdirs();
        try {
            FileWriter fw = new FileWriter(new File(dir, "req"), false);
            fw.write("remind");
            fw.close();
        } catch (Throwable ignored) {
        }
    }
}