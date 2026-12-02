#!/system/bin/sh
# =====================================================================
#  camdiag.sh — диагностика камерного стека Xiaomi/MIUI (root)
#  Цель: собрать данные для LSPosed/Magisk-модуля, отключающего
#  шумодав (NR/MFNR), повышение резкости (EDGE/ASF) и др. обработку.
#
#  Только ЧТЕНИЕ: системные файлы и настройки не изменяются.
#  Единственное действие — запуск приложения Камера на время съёмки.
#
#  Запуск (Termux / MT Manager / adb shell):
#     su -c sh /sdcard/Download/camdiag.sh
#  Опции:
#     -t N   длительность фазы съёмки, сек (по умолчанию 90)
#     -n     без фазы съёмки
#     -d     не извлекать dex камеры (меньше архив)
# =====================================================================

VER="1.4-app"
CAP_T=90
DO_CAP=1
DO_DEX=1
JDIR=""; ODIR=""; UIDA=""
while [ $# -gt 0 ]; do
  case "$1" in
    -t) shift; CAP_T="$1" ;;
    -n) DO_CAP=0 ;;
    -d) DO_DEX=0 ;;
    -j) shift; JDIR="$1" ;;
    -o) shift; ODIR="$1" ;;
    -u) shift; UIDA="$1" ;;
  esac
  shift
done

# --- root ---
if [ "$(id -u)" != "0" ]; then
  echo "[*] Нужен root, перезапускаю через su..."
  A="-t $CAP_T"; [ $DO_CAP = 0 ] && A="$A -n"; [ $DO_DEX = 0 ] && A="$A -d"
  exec su -c "sh '$0' $A"
fi

TS=$(date +%Y%m%d_%H%M%S)
DEV=$(getprop ro.product.device)
[ -z "$DEV" ] && DEV=unknown
BASE=/data/local/tmp/camdiag_$TS
OUT=$BASE/diag
DEXOUT=$BASE/dex
TMP=$BASE/tmp
mkdir -p "$OUT" "$DEXOUT" "$TMP"
LOG=$OUT/_camdiag_log.txt

# --- busybox (strings/unzip) ---
BB=""
for p in /data/adb/magisk/busybox /data/adb/ksu/bin/busybox /data/adb/ap/bin/busybox $(command -v busybox 2>/dev/null); do
  [ -x "$p" ] && { BB="$p"; break; }
done
TO=""
command -v timeout >/dev/null 2>&1 && TO="timeout"

say() { echo "[*] $*"; echo "[$(date +%H:%M:%S)] $*" >> "$LOG"; }

# run <относительный_файл> <команда-строка> [таймаут]
run() {
  f="$OUT/$1"; cmd="$2"; t="${3:-60}"
  mkdir -p "$(dirname "$f")"
  echo "### $cmd" > "$f"
  if [ -n "$TO" ]; then $TO "$t" sh -c "$cmd" >> "$f" 2>&1
  else sh -c "$cmd" >> "$f" 2>&1; fi
}

# печатные строки бинарника
lib_strings() {
  if [ -n "$BB" ]; then "$BB" strings -n 5 "$1" 2>/dev/null
  else grep -aoE '[[:print:]]{5,}' "$1" 2>/dev/null; fi
}

KW='mfnr|anr|asf|tnr|bnr|ynr|cnr|lnr|denois|noise|sharp|edge|detail|ltm|gtm|superres|super_res|_sr_|xiaomi|codeaurora|org\.quic|com\.qti|mediatek|mialgo|algoup|mivi|override|clarity|texture|halo|ee_|_ee|enhance'

# копирование конфигов (без больших бинарников)
copy_tree() {
  src="$1"
  [ -d "$src" ] || return
  find "$src" -type f -size -3072k 2>/dev/null | while read -r f; do
    case "$f" in *.so|*.bin|*.dat|*.tflite|*.dlc|*.model|*.png|*.jpg) continue ;; esac
    d="$OUT/files$(dirname "$f")"
    mkdir -p "$d" && cp -p "$f" "$d/" 2>/dev/null
  done
}

echo "=============================================="
echo " camdiag $VER — диагностика камеры ($DEV)"
echo " busybox: ${BB:-нет}"
echo "=============================================="

# данные Camera2 API от приложения
if [ -n "$JDIR" ] && [ -d "$JDIR" ]; then cp -r "$JDIR" "$OUT/java" 2>/dev/null; say "Camera2 dump из приложения добавлен"; fi

# ---------------------------------------------------------------
say "1/9 Система, сборка, свойства"
run system/uname.txt "uname -a; cat /proc/version"
run system/cpuinfo.txt "cat /proc/cpuinfo"
run system/meminfo.txt "head -5 /proc/meminfo"
run system/selinux.txt "getenforce"
run system/getprop_all.txt "getprop | sed -E 's/(serialno|imei|meid|iccid|cpuid|_mac|mac_|macaddr|wifimac|btmac)([^]]*)\]: \[[^]]*\]/\1\2]: [HIDDEN]/'"
run system/getprop_camera.txt "getprop | grep -iE 'cam|camx|chi|isp|algo|mfnr|mivi|miui|hal|soc|board|platform|hardware|vendor\.debug'"
run system/mounts.txt "cat /proc/mounts"
run system/partitions.txt "ls -la / /vendor /odm /product /system_ext /mi_ext 2>&1"

# ---------------------------------------------------------------
say "2/9 Root, Zygisk, LSPosed, модули"
run root/magisk.txt "magisk -v; magisk -V; magisk --sqlite 'select * from settings' 2>&1; magisk --denylist ls 2>&1 | head -50"
run root/ksu.txt "ksud -V 2>&1; ls -la /data/adb/ksu 2>&1"
run root/modules.txt "for m in /data/adb/modules/*; do echo \"== \$m\"; cat \"\$m/module.prop\" 2>/dev/null; ls \"\$m\"; echo; done"
run root/lspd.txt "ls -laR /data/adb/lspd 2>&1 | head -200; pm list packages | grep -iE 'lsposed|xposed|edxp'"
mkdir -p "$OUT/root/lspd_db"
cp -p /data/adb/lspd/config/modules_config.db* "$OUT/root/lspd_db/" 2>/dev/null
run root/lspd_modules_log_filtered.txt "grep -hiE 'camnoproc|tj\\.umed|com\\.android\\.camera|error|exception|fail' /data/adb/lspd/log/modules_*.log | tail -800"
run root/lspd_modules_log_tail.txt "tail -400 /data/adb/lspd/log/modules_*.log"
run root/lspd_verbose_log_filtered.txt "grep -hiE 'camnoproc|tj\\.umed|com\\.android\\.camera' /data/adb/lspd/log/verbose_*.log | tail -800"
run root/zygote_maps.txt "for p in \$(pidof zygote64 zygote); do echo \"== pid \$p\"; grep -E '\.so' /proc/\$p/maps | awk '{print \$6}' | sort -u | grep -iE 'zygisk|lsp|riru|xposed|magisk'; done"

# ---------------------------------------------------------------
say "3/9 Камерный сервис, HAL, vendor-теги (dumpsys media.camera)"
run camera/dumpsys_media_camera_idle.txt "dumpsys media.camera" 120
run camera/cmd_media_camera_help.txt "cmd media.camera help"
run camera/services.txt "service list | grep -iE 'cam'; echo; dumpsys -l | grep -iE 'cam'"
run camera/lshal.txt "lshal -ipt 2>/dev/null | grep -iE 'camera|cam' ; echo; lshal 2>/dev/null | grep -iE 'camera'"
run camera/processes.txt "ps -A -o PID,PPID,USER,NAME,ARGS | grep -iE 'cam|mialgo|algo|isp' | grep -v grep"
run camera/camera_manifest.txt "grep -ril camera /vendor/etc/vintf /odm/etc/vintf /system/etc/vintf 2>/dev/null | while read f; do echo \"== \$f\"; grep -iB3 -A12 'camera' \"\$f\"; done"
# vendor-теги отдельным файлом для быстрого поиска
grep -iE 'vendor tag|^\s+[a-zA-Z0-9_]+\.[a-zA-Z0-9_.]+\s' "$OUT/camera/dumpsys_media_camera_idle.txt" > "$OUT/camera/vendor_tags_grep.txt" 2>/dev/null

# процессы HAL: какие .so реально загружены
for p in $(ps -A -o PID,NAME | grep -iE 'camera|cam\.provider|camerahal|cameraserver' | grep -v grep | awk '{print $1}'); do
  n=$(cat /proc/$p/cmdline 2>/dev/null | tr '\0' ' ' | cut -c1-80)
  { echo "### pid $p : $n"; grep -E '\.so' /proc/$p/maps 2>/dev/null | awk '{print $6}' | sort -u; } > "$OUT/camera/maps_idle_$p.txt"
done

# ---------------------------------------------------------------
say "4/9 Приложение Камера (MiuiCamera)"
CAM_PKG=com.android.camera
run app/packages_camera.txt "pm list packages -f -U --show-versioncode 2>/dev/null | grep -iE 'cam|algo|mivi' ; echo; pm list packages -f | grep -iE 'cam'"
run app/dumpsys_package_camera.txt "dumpsys package $CAM_PKG"
run app/pm_path.txt "pm path $CAM_PKG"
run app/data_listing.txt "ls -laR /data/data/$CAM_PKG 2>&1 | head -500"
mkdir -p "$OUT/app/shared_prefs"
cp -p /data/data/$CAM_PKG/shared_prefs/*.xml "$OUT/app/shared_prefs/" 2>/dev/null
cp -p /data/data/$CAM_PKG/files/camnoproc_shots.log* "$OUT/app/" 2>/dev/null

APKS=$(pm path $CAM_PKG 2>/dev/null | sed 's/^package://')
for apk in $APKS; do
  an=$(basename "$apk" .apk)
  echo "$apk $(stat -c %s "$apk" 2>/dev/null)" >> "$OUT/app/apk_files.txt"
  if [ -n "$BB" ]; then
    "$BB" unzip -l "$apk" > "$OUT/app/apk_contents_$an.txt" 2>&1
    # мелкие конфиги из assets
    mkdir -p "$OUT/app/assets_$an"
    "$BB" unzip -o -q "$apk" 'assets/*.json' 'assets/*.xml' 'assets/*.txt' 'assets/*.cfg' 'assets/*.conf' 'assets/*.config' -d "$OUT/app/assets_$an" 2>/dev/null
    find "$OUT/app/assets_$an" -type f -size +1024k -delete 2>/dev/null
    "$BB" unzip -o -q "$apk" 'AndroidManifest.xml' -d "$OUT/app/manifest_$an" 2>/dev/null
    # dex для анализа хуков
    if [ $DO_DEX = 1 ]; then
      mkdir -p "$DEXOUT/$an"
      "$BB" unzip -o -q "$apk" 'classes*.dex' -d "$DEXOUT/$an" 2>/dev/null
    fi
    # нативные библиотеки приложения -> ключевые строки
    mkdir -p "$TMP/applib_$an"
    "$BB" unzip -o -q "$apk" 'lib/arm64-v8a/*.so' -d "$TMP/applib_$an" 2>/dev/null
    mkdir -p "$OUT/strings/app_$an"
    for so in "$TMP"/applib_$an/lib/arm64-v8a/*.so; do
      [ -f "$so" ] || continue
      b=$(basename "$so")
      lib_strings "$so" | grep -iE "$KW" | sort -u | head -3000 > "$OUT/strings/app_$an/$b.txt"
      [ -s "$OUT/strings/app_$an/$b.txt" ] || rm -f "$OUT/strings/app_$an/$b.txt"
    done
    rm -rf "$TMP/applib_$an"
  fi
done
# библиотеки, распакованные системой (extractNativeLibs)
ls -la /data/app/*/$CAM_PKG*/lib/arm64 /system/priv-app/MiuiCamera/lib/arm64 /product/priv-app/MiuiCamera/lib/arm64 > "$OUT/app/native_lib_dirs.txt" 2>&1

# ---------------------------------------------------------------
say "5/9 Конфиги камеры (vendor/odm/system/product)"
for d in /vendor/etc/camera /odm/etc/camera /system/etc/camera /product/etc/camera /system_ext/etc/camera /mi_ext/etc/camera /vendor/etc/camera_config /data/vendor/camera; do
  copy_tree "$d"
done
for f in /vendor/etc/camera/camxoverridesettings.txt /data/vendor/camera/camxoverridesettings.txt /vendor/etc/camera/camera_config.xml /vendor/etc/media_profiles*.xml /vendor/etc/media_codecs*.xml; do
  [ -f "$f" ] && { mkdir -p "$OUT/files$(dirname "$f")"; cp -p "$f" "$OUT/files$(dirname "$f")/"; }
done
# device_features MIUI (флаги возможностей камеры)
for f in $(find /system /product /vendor /odm /mi_ext /system_ext -path '*device_features*' -name "*.xml" 2>/dev/null); do
  echo "$f" >> "$OUT/files/device_features_list.txt"
  case "$f" in *"/$DEV.xml"|*"/${DEV}_"*) mkdir -p "$OUT/files$(dirname "$f")"; cp -p "$f" "$OUT/files$(dirname "$f")/" ;; esac
done
run files/data_vendor_camera_listing.txt "ls -laR /data/vendor/camera /mnt/vendor/persist/camera /persist/camera 2>&1 | head -400"

# ---------------------------------------------------------------
say "6/9 Индекс файлов камеры/алгоритмов на разделах"
LIST="$OUT/index/camera_files.txt"
mkdir -p "$OUT/index"
for d in /vendor /odm /system /system_ext /product /mi_ext; do
  [ -d "$d" ] || continue
  find "$d" -type f \( -iname '*cam*' -o -iname '*mialgo*' -o -iname '*mfnr*' -o -iname '*algo*' \
       -o -iname 'libchi*' -o -iname 'chi*' -o -iname '*isp*' -o -iname '*tuning*' -o -iname '*chromatix*' \
       -o -iname '*arcsoft*' -o -iname '*mpbase*' -o -iname '*mtkcam*' -o -iname 'com.qti.*' \
       -o -iname 'com.xiaomi.*' -o -iname 'com.mi.*' -o -iname '*anr*' -o -iname '*sharp*' \
       -o -iname '*denois*' -o -iname '*mivi*' -o -iname '*imgsensor*' -o -iname '*sensor*.so' \) 2>/dev/null
done | sort -u > "$TMP/files.lst"
while read -r f; do echo "$(stat -c '%s' "$f" 2>/dev/null) $f"; done < "$TMP/files.lst" > "$LIST"
run index/vendor_lib64_camera_tree.txt "ls -laR /vendor/lib64/camera /vendor/lib64/hw /odm/lib64/camera /odm/lib64/hw 2>&1"
run index/vendor_etc_camera_tree.txt "ls -laR /vendor/etc/camera /odm/etc/camera 2>&1"

# ---------------------------------------------------------------
say "7/9 Ключевые строки из нативных библиотек (может занять 1-3 мин)"
grep -E '\.so$' "$TMP/files.lst" > "$TMP/libs.lst"
cat "$OUT"/camera/maps_idle_*.txt 2>/dev/null | grep -E '^/.*\.so$' | grep -vE '^/(apex|system/lib64/lib(c|m|dl|log|utils|cutils|binder|hidl|base|c\+\+)\.so)' >> "$TMP/libs.lst"
sort -u "$TMP/libs.lst" -o "$TMP/libs.lst"
N=$(wc -l < "$TMP/libs.lst"); i=0
mkdir -p "$OUT/strings/sys" "$OUT/strings/tags"
while read -r so; do
  i=$((i+1)); [ $((i % 25)) = 0 ] && echo "    ... $i / $N"
  [ -f "$so" ] || continue
  key=$(echo "$so" | sed 's#^/##; s#/#__#g')
  lib_strings "$so" > "$TMP/s.txt"
  grep -iE "$KW" "$TMP/s.txt" | sort -u | head -3000 > "$OUT/strings/sys/$key.txt"
  [ -s "$OUT/strings/sys/$key.txt" ] || rm -f "$OUT/strings/sys/$key.txt"
  # похожие на vendor-теги имена: a.b.c / a.b.c.d
  # все имена системных свойств из библиотеки (для поиска bypass/disable)
  grep -oE '(persist|vendor|debug|ro)\.[A-Za-z0-9_.]{4,}' "$TMP/s.txt" | sed "s#^#$key #" >> "$OUT/strings/all_props_by_lib.txt"
  # полные строки плагинов MIVI и алгоритмов Xiaomi
  case "$so" in
    */camera/plugins/*|*mialgo*|*ellc*|*supernight*|*mihdr*|*aiie*) mkdir -p "$OUT/strings/full"; head -40000 "$TMP/s.txt" > "$OUT/strings/full/$key.txt" ;;
  esac
  grep -E '^[a-z][a-zA-Z0-9_]*(\.[a-zA-Z0-9_]+){2,}$' "$TMP/s.txt" | grep -vE '\.(so|xml|txt|bin|json)$' | sort -u | head -3000 > "$OUT/strings/tags/$key.txt"
  [ -s "$OUT/strings/tags/$key.txt" ] || rm -f "$OUT/strings/tags/$key.txt"
done < "$TMP/libs.lst"
rm -f "$TMP/s.txt"
[ -f "$OUT/strings/all_props_by_lib.txt" ] && awk '{print $2}' "$OUT/strings/all_props_by_lib.txt" | sort | uniq -c | sort -rn > "$OUT/strings/all_props_unique.txt"

# ---------------------------------------------------------------
if [ $DO_CAP = 1 ]; then
  say "8/9 Фаза съёмки (${CAP_T} c): логи, мониторинг тегов, снимки состояния"
  C="$OUT/capture"; mkdir -p "$C"
  TAGS="android.noiseReduction.mode,android.edge.mode,android.control.mode,android.control.captureIntent,android.control.sceneMode,android.control.aeMode,android.hotPixel.mode,android.shading.mode,android.tonemap.mode,android.colorCorrection.aberrationMode,android.lens.opticalStabilizationMode,android.control.videoStabilizationMode,android.statistics.lensShadingMapMode,android.sensor.sensitivity,android.sensor.exposureTime,android.control.zoomRatio,android.distortionCorrection.mode,android.jpeg.quality"
  WATCH=0
  for t in "$TAGS" "android.noiseReduction.mode,android.edge.mode" "3a"; do
    if cmd media.camera watch start -m "$t" > "$C/watch_start.txt" 2>&1 && ! grep -qiE 'error|invalid|unknown|usage' "$C/watch_start.txt"; then
      WATCH=1; echo "tags: $t" >> "$C/watch_start.txt"; break
    fi
    cmd media.camera watch stop >/dev/null 2>&1
  done

  logcat -b all -c 2>/dev/null
  logcat -b all -v threadtime > "$C/logcat_all.txt" 2>&1 &
  LPID=$!

  ls -lt /sdcard/DCIM/Camera 2>/dev/null | head -5 > "$C/dcim_before.txt"
  am start -a android.media.action.STILL_IMAGE_CAMERA >/dev/null 2>&1 || monkey -p $CAM_PKG 1 >/dev/null 2>&1

  echo ""
  echo "  >>> Сейчас откроется Камера. У вас ${CAP_T} секунд:"
  echo "      1) режим ФОТО, основная камера — 2 снимка"
  echo "      2) переключитесь на 0.6x / 2x / 5x — по 1 снимку на каждую"
  echo "      3) если есть режим PRO — 1 снимок"
  echo "      Потом просто вернитесь сюда, скрипт продолжит сам."
  echo ""

  el=0; snap=0
  while [ $el -lt $CAP_T ]; do
    sleep 5; el=$((el+5))
    echo "    ... $el / $CAP_T c"
    if [ $((el % 10)) = 0 ]; then
      snap=$((snap+1))
      run capture/dumpsys_media_camera_t$el.txt "dumpsys media.camera" 60
      for p in $(ps -A -o PID,NAME | grep -iE 'camera|cam\.provider|mialgo|algo' | grep -v grep | awk '{print $1}'); do
        [ -f "$C/maps_active_$p.txt" ] && continue
        n=$(cat /proc/$p/cmdline 2>/dev/null | tr '\0' ' ' | cut -c1-80)
        { echo "### pid $p : $n"; grep -E '\.so|\.apk|\.dex|\.jar|\.odex|\.vdex' /proc/$p/maps 2>/dev/null | awk '{print $6}' | sort -u; } > "$C/maps_active_$p.txt"
      done
      ps -A -o PID,PPID,USER,NAME,ARGS | grep -iE 'cam|algo' | grep -v grep > "$C/ps_t$el.txt"
    fi
  done

  grep -hiE 'camnoproc|tj\.umed' /data/adb/lspd/log/modules_*.log 2>/dev/null | tail -300 > "$C/lspd_modules_log_after.txt"
  [ $WATCH = 1 ] && { cmd media.camera watch dump > "$C/watch_dump.txt" 2>&1; cmd media.camera watch stop >/dev/null 2>&1; }
  run capture/dumpsys_media_camera_end.txt "dumpsys media.camera" 60
  kill $LPID 2>/dev/null
  sleep 1
  ls -lt /sdcard/DCIM/Camera 2>/dev/null | head -15 > "$C/dcim_after.txt"
  cp -p /data/data/$CAM_PKG/files/camnoproc_shots.log "$C/" 2>/dev/null
  grep -iE 'camx|chi|mialgo|mfnr|anr|edge|sharp|nr_|denois|algoup|xiaomi|mivi|camera' "$C/logcat_all.txt" > "$C/logcat_camera_filtered.txt" 2>/dev/null
else
  say "8/9 Фаза съёмки пропущена (-n)"
fi

# ---------------------------------------------------------------
say "9/9 Сводка и упаковка"
S="$OUT/SUMMARY.txt"
{
  echo "camdiag $VER   $(date)"
  echo "model:        $(getprop ro.product.model)  ($(getprop ro.product.marketname))"
  echo "device:       $DEV / $(getprop ro.product.name)"
  echo "board/soc:    $(getprop ro.board.platform) / $(getprop ro.soc.manufacturer) $(getprop ro.soc.model) / hw=$(getprop ro.hardware)"
  echo "android:      $(getprop ro.build.version.release) (SDK $(getprop ro.build.version.sdk)), patch $(getprop ro.build.version.security_patch)"
  echo "miui:         $(getprop ro.miui.ui.version.name) / $(getprop ro.build.version.incremental) / region $(getprop ro.miui.region)"
  echo "fingerprint:  $(getprop ro.build.fingerprint)"
  echo "kernel:       $(uname -r)"
  echo "selinux:      $(getenforce 2>/dev/null)"
  echo "magisk:       $(magisk -v 2>/dev/null) ($(magisk -V 2>/dev/null))   ksu: $(ksud -V 2>/dev/null)"
  echo "busybox:      ${BB:-none}"
  echo "lsposed:      $(cat /data/adb/modules/*lsposed*/module.prop 2>/dev/null | grep -E '^(version|name)=' | tr '\n' ' ')"
  echo "camera app:   $(dumpsys package $CAM_PKG | grep -m1 versionName | tr -d ' ')  $(dumpsys package $CAM_PKG | grep -m1 versionCode | awk '{print $1}')"
  echo "camera apks:  $APKS"
  echo "cameras:      $(grep -cE '^== Camera device|Camera ID:|== Camera [0-9]+' "$OUT/camera/dumpsys_media_camera_idle.txt" 2>/dev/null) (grep count)"
  echo "camxoverride: vendor=$( [ -f /vendor/etc/camera/camxoverridesettings.txt ] && echo yes || echo no ) data=$( [ -f /data/vendor/camera/camxoverridesettings.txt ] && echo yes || echo no )"
  echo "qcom camx:    $(ls /vendor/lib64/hw/camera.qcom.so /vendor/lib64/libcamxexternalformatutils.so 2>/dev/null | tr '\n' ' ')"
  echo "mtk cam:      $(ls /vendor/lib64/libmtkcam* 2>/dev/null | head -3 | tr '\n' ' ')"
  echo "libs scanned: $(wc -l < "$TMP/libs.lst" 2>/dev/null)"
  echo "tag watch:    ${WATCH:-n/a}"
} > "$S"
cat "$S"

DST=/sdcard/Download
[ -d "$DST" ] || DST=/data/local/tmp
A1="$DST/camdiag_${DEV}_${TS}.tar.gz"
A2="$DST/camdiag_${DEV}_${TS}_dex.tar.gz"
rm -rf "$TMP"
TAR="tar"; [ -n "$BB" ] && TAR="$BB tar"
$TAR -czf "$A1" -C "$BASE" diag 2>>"$LOG"
if [ $DO_DEX = 1 ] && [ -n "$(ls -A "$DEXOUT" 2>/dev/null)" ]; then
  $TAR -czf "$A2" -C "$BASE" dex 2>/dev/null
else A2=""; fi
chmod 644 "$A1" $A2 2>/dev/null
echo "SAVED:$A1"
[ -n "$A2" ] && echo "SAVED:$A2"

# копии в папку приложения (для кнопки «Поделиться»)
to_app() {
  [ -f "$1" ] || return
  b="$ODIR/$(basename "$1")"
  cp "$1" "$b" || return
  [ -n "$UIDA" ] && chown "$UIDA:$UIDA" "$b"
  chmod 644 "$b"
  CTX=$(ls -Zd "$ODIR" 2>/dev/null | awk '{print $1}')
  [ -n "$CTX" ] && chcon "$CTX" "$b" 2>/dev/null
  echo "ARCHIVE_APP:$b"
}
if [ -n "$ODIR" ] && [ -d "$ODIR" ]; then
  to_app "$A1"
  [ -n "$A2" ] && to_app "$A2"
  rm -rf "$BASE"
fi

echo ""
echo "=============================================="
echo " ГОТОВО. Пришлите файлы:"
echo "  1) $A1   ($(( $(stat -c %s "$A1") / 1024 )) КБ)"
[ -n "$A2" ] && echo "  2) $A2   ($(( $(stat -c %s "$A2") / 1024 )) КБ)"
echo " Рабочая папка: $BASE (можно удалить)"
echo "=============================================="
