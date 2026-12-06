#!/system/bin/sh
# Runs as root. Read-only recon of the Carrom Pool install; copies any
# libgame-CARROM* it finds into /sdcard/Download/JahidAim/.
PKG=com.miniclip.carrom
OUT=/sdcard/Download/JahidAim
mkdir -p "$OUT"
DIRS="/data/app /data/data/$PKG /data/user/0/$PKG /data/user_de/0/$PKG /sdcard/Android/data/$PKG /sdcard/Android/obb/$PKG"

echo "== uid"; id
echo "== pid"
PID=$(pidof $PKG | cut -d' ' -f1)
echo "${PID:-not running}"
echo "== version"
dumpsys package $PKG | grep -E "versionName|versionCode" | head -4
echo "== maps lines mentioning libgame-CARROM or the package (start-end perms offset path)"
if [ -n "$PID" ]; then
  grep -E "libgame-CARROM|$PKG" /proc/$PID/maps | awk '{print $1, $2, $3, $6}' | head -80
fi
echo "== libgame-CARROM* on disk"
for d in $DIRS; do
  find "$d" -path "*$PKG*" -name 'libgame-CARROM*' 2>/dev/null
done
echo "== copying"
for d in $DIRS; do
  find "$d" -path "*$PKG*" -name 'libgame-CARROM*' 2>/dev/null | while read -r f; do
    if cp "$f" "$OUT/"; then echo "copied $f"; else echo "copy failed $f"; fi
  done
done
echo "== private dir top level"
ls -la /data/data/$PKG 2>&1 | head -40
echo "== private files (depth-limited)"
find /data/data/$PKG/files -maxdepth 3 2>/dev/null | head -80
