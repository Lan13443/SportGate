#!/bin/bash
# SportGate build —— 双通道版（Shizuku 直连 + root 守护）
set -u
cd /sdcard/pj/sportgate || exit 1
rm -rf out dex res.zip linked.apk SportGate.apk
mkdir -p out dex assets

echo '== shizuku aar (unpack classes.jar once) =='
mkdir -p libs/api libs/provider libs/aidl
[ -f libs/api/classes.jar ] || unzip -o -q api.aar classes.jar -d libs/api
[ -f libs/provider/classes.jar ] || unzip -o -q provider.aar classes.jar -d libs/provider
[ -f libs/aidl/classes.jar ] || unzip -o -q aidl.aar classes.jar -d libs/aidl
ls -l libs/*/classes.jar

echo '== stage assets =='
cp -f gate.sh assets/gate.sh || exit 1

AJ=/root/android-sdk/android-13/android.jar
SCP="$AJ:libs/api/classes.jar:libs/provider/classes.jar:libs/aidl/classes.jar"

echo '== javac =='
javac --release 8 -nowarn -cp "$SCP" -d out $(find src -name '*.java') || exit 1

echo '== d8 =='
CLASSES=$(find out/com/wa2000/sportgate -name '*.class')
java -cp /sdcard/r8.jar com.android.tools.r8.D8 --release --min-api 29 --lib "$AJ" \
  --output dex $CLASSES libs/api/classes.jar libs/provider/classes.jar libs/aidl/classes.jar || exit 1
ls -la dex/classes.dex

echo '== aapt2 =='
aapt2 compile --dir res -o res.zip || exit 1
aapt2 link -o linked.apk -I "$AJ" \
  --manifest AndroidManifest.xml -A assets res.zip || exit 1

echo '== add dex =='
python3 - <<'EOF'
import zipfile
z = zipfile.ZipFile('/sdcard/pj/sportgate/linked.apk', 'a', zipfile.ZIP_DEFLATED)
z.write('/sdcard/pj/sportgate/dex/classes.dex', 'classes.dex')
z.close()
print('dex added')
EOF

echo '== sign =='
/root/android-sdk/android-14/apksigner sign \
  --ks /sdcard/pj/wa.jks --ks-pass pass:wa2000wa --key-pass pass:wa2000wa \
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
  --out /sdcard/pj/sportgate/SportGate.apk /sdcard/pj/sportgate/linked.apk || exit 1

echo '== verify =='
/root/android-sdk/android-14/apksigner verify --print-certs /sdcard/pj/sportgate/SportGate.apk | head -3
ls -la /sdcard/pj/sportgate/SportGate.apk
unzip -l /sdcard/pj/sportgate/SportGate.apk | grep -E 'assets/|classes.dex'