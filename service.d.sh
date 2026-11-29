#!/system/bin/sh
# SportGate 守护开机自启（KernelSU / Magisk service.d）
# 由 init 启动，cgroup 属于 system，不会被 App 的进程组连坐

# 等数据分区解锁、/sdcard 就绪（最多等 120 秒）
i=0
while [ $i -lt 60 ]; do
    if [ -f /sdcard/pj/sportgate/daemon.sh ]; then
        break
    fi
    sleep 2
    i=$((i + 1))
done

if [ -f /sdcard/pj/sportgate/daemon.sh ]; then
    setsid nohup sh /sdcard/pj/sportgate/daemon.sh >/dev/null 2>&1 &
fi
