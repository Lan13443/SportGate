package com.wa2000.sportgate;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.InputStream;
import java.io.InputStreamReader;

import moe.shizuku.server.IRemoteProcess;
import moe.shizuku.server.IShizukuService;
import rikka.shizuku.Shizuku;

/**
 * 方案一（推荐）的通道：通过 Shizuku 以 shell 身份直接执行 gate.sh。
 * 零常驻：执行完就结束，不留下任何后台进程。
 */
public final class ShizukuRunner {

    /** 打包在 assets 里的脚本名 */
    public static final String SCRIPT = "gate.sh";

    private ShizukuRunner() {
    }

    /** Shizuku 服务是否在线（不代表本 App 已被授权） */
    public static boolean binderAlive() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    /** 服务在线且本 App 已获授权 */
    public static boolean ready() {
        try {
            if (!Shizuku.pingBinder()) {
                return false;
            }
            return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 把 assets/gate.sh 释放到外部私有目录，返回脚本路径。
     * 这样用户只需要装一个 APK，不用手动往手机里放脚本。
     */
    public static File ensureScript(Context ctx) {
        File dir = ctx.getExternalFilesDir(null);
        if (dir == null) {
            dir = new File("/sdcard/Android/data/" + ctx.getPackageName() + "/files");
        }
        dir.mkdirs();
        File out = new File(dir, SCRIPT);

        InputStream is = null;
        FileOutputStream fos = null;
        try {
            is = ctx.getAssets().open(SCRIPT);
            fos = new FileOutputStream(out);
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) {
                fos.write(buf, 0, n);
            }
        } catch (Throwable t) {
            debug(ctx, "release script failed: " + t);
        } finally {
            try {
                if (fos != null) {
                    fos.close();
                }
            } catch (Throwable ignored) {
            }
            try {
                if (is != null) {
                    is.close();
                }
            } catch (Throwable ignored) {
            }
        }

        if (!out.exists() || out.length() < 100) {
            // 兜底：老版本放在 /sdcard/pj/sportgate 的脚本
            File legacy = new File("/sdcard/pj/sportgate/gate.sh");
            if (legacy.exists()) {
                return legacy;
            }
        }
        return out;
    }

    /**
     * 以 shell 身份执行 gate.sh。
     *
     * @return gate.sh 输出的 RESULT 内容；通道不可用时返回 null（交给调用方降级）
     */
    public static String exec(Context ctx, String mode) {
        File script = ensureScript(ctx);
        if (!script.exists()) {
            debug(ctx, "script missing: " + script);
            return null;
        }
        IRemoteProcess rp = null;
        try {
            IBinder binder = Shizuku.getBinder();
            if (binder == null) {
                return null;
            }
            IShizukuService svc = IShizukuService.Stub.asInterface(binder);
            rp = svc.newProcess(new String[]{"sh", script.getAbsolutePath(), mode}, null, null);
            if (rp == null) {
                return null;
            }

            StringBuilder all = new StringBuilder();
            String result = null;
            InputStream is = new ParcelFileDescriptor.AutoCloseInputStream(rp.getInputStream());
            BufferedReader r = new BufferedReader(new InputStreamReader(is, "UTF-8"));
            String line;
            while ((line = r.readLine()) != null) {
                all.append(line).append('\n');
                if (line.startsWith("RESULT:")) {
                    result = line.substring("RESULT:".length()).trim();
                }
            }
            try {
                r.close();
            } catch (Throwable ignored) {
            }
            try {
                rp.waitFor();
            } catch (Throwable ignored) {
            }

            debug(ctx, "shizuku ok:\n" + all);
            if (result == null) {
                return "已执行（脚本无返回）";
            }
            return result;
        } catch (Throwable t) {
            debug(ctx, "shizuku fail: " + t);
            try {
                if (rp != null) {
                    rp.destroy();
                }
            } catch (Throwable ignored) {
            }
            return null;
        }
    }

    static void debug(Context ctx, String text) {
        try {
            File dir = ctx.getExternalFilesDir(null);
            if (dir == null) {
                return;
            }
            dir.mkdirs();
            FileWriter fw = new FileWriter(new File(dir, "app_debug.log"), true);
            fw.write(text + "\n");
            fw.close();
        } catch (Throwable ignored) {
        }
    }
}