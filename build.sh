#!/bin/bash
# SportGate build (KSU kroot edition)
set -u
cd /sdcard/pj/sportgate || exit 1
rm -rf out dex res.zip linked.apk SportGate.apk lib
mkdir -p out dex lib/arm64-v8a

echo '== native (disabled: daemon mode) =='

echo '== javac =='
javac --release 8 -nowarn -cp /root/android-sdk/android-13/android.jar -d out $(find src -name '*.java') || exit 1

echo '== d8 =='
CLASSES=$(find out/com/wa2000/sportgate -name '*.class')
java -cp /sdcard/r8.jar com.android.tools.r8.D8 --release --lib /root/android-sdk/android-13/android.jar \
  --output dex $CLASSES || exit 1
ls -la dex/classes.dex

echo '== aapt2 =='
aapt2 compile --dir res -o res.zip || exit 1
aapt2 link -o linked.apk -I /root/android-sdk/android-13/android.jar \
  --manifest AndroidManifest.xml -A assets res.zip || exit 1

echo '== add dex + lib =='
python3 - <<'EOF'
import zipfile
z = zipfile.ZipFile('/sdcard/pj/sportgate/linked.apk', 'a', zipfile.ZIP_DEFLATED)
z.write('/sdcard/pj/sportgate/dex/classes.dex', 'classes.dex')
z.close()
print('dex + lib added')
EOF

echo '== sign =='
/root/android-sdk/android-14/apksigner sign \
  --ks /sdcard/pj/wa.jks --ks-pass pass:wa2000wa --key-pass pass:wa2000wa \
  --out /sdcard/pj/sportgate/SportGate.apk /sdcard/pj/sportgate/linked.apk || exit 1

echo '== verify =='
/root/android-sdk/android-14/apksigner verify --print-certs /sdcard/pj/sportgate/SportGate.apk | head -3
ls -la /sdcard/pj/sportgate/SportGate.apk
unzip -l /sdcard/pj/sportgate/SportGate.apk | grep -E 'lib/|dex'