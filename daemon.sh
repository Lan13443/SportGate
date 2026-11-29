#!/system/bin/sh
# SportGate 守护：监听 App 私有目录的 req 文件，执行 gate.sh 并回写结果
# 启动方式: nohup sh /sdcard/pj/sportgate/daemon.sh >/dev/null 2>&1 &
APPDIR=/sdcard/Android/data/com.wa2000.sportgate/files
# 单实例保护：已有守护在跑就直接退出（防止开机自启和手动启动重复拉起）
PIDF=/data/local/tmp/.sportgate_daemon.pid
if [ -f "$PIDF" ]; then
  OLDPID=$(cat "$PIDF" 2>/dev/null)
  if [ -n "$OLDPID" ] && kill -0 "$OLDPID" 2>/dev/null; then
    echo "daemon already running: $OLDPID"
    exit 0
  fi
fi
echo $$ > "$PIDF"
# 尽量不被低内存回收（需要 root，失败无所谓）
echo -1000 > /proc/$$/oom_score_adj 2>/dev/null
# gate.sh 定位：优先用守护脚本同目录的副本，否则用 APK 自动释放的那份
SELFDIR=$(cd "$(dirname "$0")" 2>/dev/null && pwd)
if [ -n "$SELFDIR" ] && [ -f "$SELFDIR/gate.sh" ]; then
  GATE="$SELFDIR/gate.sh"
else
  GATE="$APPDIR/gate.sh"
fi
REQ=$APPDIR/req
RES=$APPDIR/res

while :; do
  if [ -f "$REQ" ]; then
    mode=$(cat "$REQ" 2>/dev/null | tr -d ' \r\n')
    rm -f "$REQ"
    case "$mode" in
      in|out|remind)
        out=$(sh "$GATE" "$mode" 2>&1)
        res=$(echo "$out" | grep '^RESULT:' | tail -1)
        [ -z "$res" ] && res="RESULT:已执行但没有拿到结果"
        echo "$res" > "$RES"
        ;;
      *)
        echo "RESULT:参数错误" > "$RES"
        ;;
    esac
  fi
  sleep 1
done