#!/system/bin/sh
# 运动世界 · 给予/撤销权限 一键脚本
# 用法: sh gate.sh in | out
export PATH=/system/bin:/system/xbin:/vendor/bin:$PATH
PKG=com.zjwh.android_wh_physicalfitness
SVC="$PKG/com.acse.ottn.service.ShopHelperService"
A11Y_LTT=hello.litiaotiao.app/.LttService
A11Y_CTS=com.akslabs.circletosearch/.CircleToSearchAccessibilityService
# 日志与备份写在脚本自身所在目录（APK 释放到外部私有目录时自动跟随）
DIR=$(cd "$(dirname "$0")" 2>/dev/null && pwd)
[ -z "$DIR" ] && DIR=/sdcard/Android/data/com.wa2000.sportgate/files
LOG="$DIR/last_$1.log"

post() {
  cmd notification post -S bigtext -t "$1" wa_gate "$2" >/dev/null 2>&1
}

log() {
  echo "$(date '+%m-%d %H:%M:%S') $*" >>"$LOG"
}

cur_a11y() {
  settings get secure enabled_accessibility_services 2>/dev/null | tr -d '\r'
}

do_in() {
  cur=$(cur_a11y)
  echo "$cur" > "$DIR/a11y_backup.txt"
  log "[in] before: $cur"

  # ---- 1) 权限体检 + 补回 ----
  FIXED=""
  for P in android.permission.ACCESS_FINE_LOCATION android.permission.ACCESS_BACKGROUND_LOCATION android.permission.ACTIVITY_RECOGNITION; do
    if ! dumpsys package $PKG 2>/dev/null | grep -q "$P: granted=true"; then
      pm grant $PKG $P >/dev/null 2>&1
      FIXED="$FIXED ${P##*.}"
    fi
  done
  MISS=""
  for P in android.permission.ACCESS_FINE_LOCATION android.permission.ACCESS_BACKGROUND_LOCATION android.permission.ACTIVITY_RECOGNITION; do
    dumpsys package $PKG 2>/dev/null | grep -q "$P: granted=true" || MISS="$MISS ${P##*.}"
  done
  if [ -n "$MISS" ]; then
    post "给予权限失败" "权限补不回来:$MISS"
    log "[in] FAIL perm:$MISS"
    echo "RESULT:失败 权限缺失:$MISS"
    return 1
  fi
  if [ -n "$FIXED" ]; then PERM="已补:$FIXED"; else PERM="权限齐全"; fi

  # ---- 2) 无障碍合并写回 ----
  base=$(echo "$cur" | tr ':' '\n' | grep -v 'ShopHelperService' | grep -v '^$' | tr '\n' ':')
  base=${base%:}
  case ":$base:" in
    *":$A11Y_LTT:"*) ;;
    *) base="${base:+$base:}$A11Y_LTT" ;;
  esac
  case ":$base:" in
    *":$A11Y_CTS:"*) ;;
    *) base="${base:+$base:}$A11Y_CTS" ;;
  esac
  new="$base:$SVC"
  settings put secure enabled_accessibility_services "$new" >/dev/null 2>&1
  sleep 1
  chk=$(cur_a11y)
  case "$chk" in
    *ShopHelperService*) A11Y=1 ;;
    *)
      settings put secure enabled_accessibility_services "$new" >/dev/null 2>&1
      sleep 1
      chk=$(cur_a11y)
      case "$chk" in
        *ShopHelperService*) A11Y=1 ;;
        *) A11Y=0 ;;
      esac
      ;;
  esac
  log "[in] after: $chk"

  # ---- 3) locusmimic 作用域体检（只警告不阻断）----
  if [ ! -r /data/adb/lspd/config/modules_config.db ]; then
    LMM="作用域:跳过检查(shell权限读不到LSPosed库)"
  elif grep -aq 'com.zjwh.android_wh_physicalfitness' /data/adb/lspd/config/modules_config.db 2>/dev/null; then
    LMM="locusmimic作用域OK"
  else
    LMM="警告:LSPosed库里没找到作用域"
  fi

  # ---- 4) 拉起 App ----
  if [ "$A11Y" = "1" ]; then
    am start -n "$PKG/.mvi.splash.SplashActivity" >/dev/null 2>&1
    sleep 1
    APP="已拉起App"
  else
    APP="无障碍没写进去,没拉起App"
  fi

  if [ "$A11Y" = "1" ]; then TITLE="给予权限完成"; else TITLE="给予权限失败"; fi
  if [ "$A11Y" = "1" ]; then A11Y_TXT="OK"; else A11Y_TXT="FAIL"; fi
  BODY="$PERM ｜ 无障碍:$A11Y_TXT ｜ $LMM ｜ $APP"
  post "$TITLE" "$BODY"
  log "[in] RESULT $TITLE | $BODY"
  echo "RESULT:$TITLE"
  [ "$A11Y" = "1" ]
}

do_out() {
  UID_NUM=$(dumpsys package $PKG 2>/dev/null | grep -m1 'userId=' | sed 's/.*userId=\([0-9]*\).*/\1/')
  [ -z "$UID_NUM" ] && UID_NUM=0
  P0=$(ps -A -o name 2>/dev/null | grep -c "^$PKG")
  am force-stop $PKG >/dev/null 2>&1
  sleep 1
  N=0
  while :; do
    P=$(ps -A -o name 2>/dev/null | grep -c "^$PKG")
    A=$(cur_a11y | grep -c ShopHelperService)
    ST=$(am get-uid-state "$UID_NUM" 2>/dev/null)
    if [ "$P" -eq 0 ] && [ "$A" -eq 0 ]; then break; fi
    if [ "$N" -ge 2 ]; then break; fi
    N=$((N + 1))
    log "[out] retry $N (proc=$P a11y=$A)"
    am force-stop $PKG >/dev/null 2>&1
    sleep 1
  done
  ALARM=$(dumpsys alarm 2>/dev/null | grep 'Alarm{' | grep -c "$PKG")
  if [ "$P" -eq 0 ] && [ "$A" -eq 0 ]; then TITLE="撤销权限完成"; else TITLE="撤销权限未完成"; fi
  BODY="杀前进程:$P0 ｜ 残留进程:$P ｜ uid_state:$ST ｜ 无障碍残留:$A ｜ alarm:$ALARM ｜ 重试:$N"
  post "$TITLE" "$BODY"
  log "[out] RESULT $TITLE | $BODY"
  echo "RESULT:$TITLE"
}

do_remind() {
  if cur_a11y | grep -q ShopHelperService; then
    post "运动世界提醒" "90分钟了，还没撤销权限。要不要现在点一下？"
    echo "RESULT:已发提醒"
  else
    echo "RESULT:无需提醒"
  fi
}

case "$1" in
  in) do_in ;;
  out) do_out ;;
  remind) do_remind ;;
  *)
    echo "usage: sh gate.sh in|out|remind"
    exit 2
    ;;
esac
exit 0