#!/usr/bin/env bash
# AI 助手全屏动效的预览截图（模拟器上跑，动画开着）：空闲 / 在听（假音量）/ 在想 / 深色，每个状态隔 0.4 秒连拍 3 张看动。
# 只截图，不挡任何东西；结果在 gemshots/，CI 作为 artifact「gemshots」上传。
set -u
P=com.zhishi.timetable.ai.next
A=com.zhishi.timetable.MainActivity
O=gemshots; mkdir -p $O
hook() { adb shell am start -n $P/$A "$@" > /dev/null; }
burst() { sleep "${2:-3}"; for k in 1 2 3; do adb exec-out screencap -p > "$O/$1-$k.png"; sleep 0.4; done; rec "$1"; }
# 录 3 秒屏（看粒子 / 光边逐帧怎么动，CI 外面抽帧拼对比图）
# 边触发边录（涌出 / 进出在想）：先在后台开录，0.6 秒后执行触发命令
recon() { n=$1; shift; adb shell screenrecord --time-limit 5 --bit-rate 12000000 /sdcard/$n.mp4 > /dev/null 2>&1 & RP=$!; sleep 0.6; "$@"; wait $RP; adb pull /sdcard/$n.mp4 "$O/$n.mp4" > /dev/null 2>&1; adb shell rm -f /sdcard/$n.mp4; }
rec() { adb shell screenrecord --time-limit 3 --bit-rate 12000000 /sdcard/rec.mp4 > /dev/null 2>&1; adb pull /sdcard/rec.mp4 "$O/$1.mp4" > /dev/null 2>&1; adb shell rm -f /sdcard/rec.mp4; }
adb wait-for-device
for i in $(seq 1 90); do [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = "1" ] && break; sleep 2; done
adb shell settings put global hide_error_dialogs 1
adb shell svc power stayon true
for s in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $s 1; done
sleep 10
for i in $(seq 1 48); do l=$(adb shell cat /proc/loadavg | cut -d' ' -f1); awk "BEGIN{exit !($l < 6)}" && break; sleep 5; done
adb shell input keyevent KEYCODE_WAKEUP
adb install -r -g out/test-debug.apk || { echo "INSTALL FAILED"; exit 1; }
adb shell cmd package compile -m speed -f $P > /dev/null 2>&1
for t in 1 2 3 4 5 6; do
  hook --ez seed true
  for i in $(seq 1 40); do adb logcat -d -b system | grep -q "Displayed $P/" && break; sleep 1; done
  sleep 8
  adb shell pidof $P > /dev/null && break
  adb shell am force-stop $P; adb logcat -b system -c; sleep 5
done
hook --es setlang zh; sleep 10
for i in $(seq 1 20); do adb shell pidof $P > /dev/null && break; sleep 1; done
hook --ez fresh false --es tour none; sleep 2
python3 tools/fake_ai.py 8766 2> $O/fake-ai.log &
FA=$!
sleep 1; adb reverse tcp:8766 tcp:8766
hook --ez seed true --ei mode 1; sleep 3
hook --es aifake http://127.0.0.1:8766; sleep 1
hook --ez aisheet true; sleep 3
adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
b=$(adb shell cat /sdcard/ui.xml | tr '>' '\n' | grep -F 'text="知道了' | head -1 | sed -nE 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/p')
[ -n "$b" ] && { read -r x1 y1 x2 y2 <<< "$b"; adb shell input tap $(( (x1+x2)/2 )) $(( (y1+y2)/2 )); sleep 1; }
hook --ez aisheet true; sleep 2
# 打开面板的涌出（先收起面板再打开）
adb shell input keyevent KEYCODE_BACK; sleep 2
recon entry hook --ez aisheet true
burst idle 2
recon listen-in hook --ez aisheet true --es asrpartial "周四的物理挪到周五" --ez asrarmed false --ef asrlevel 0.85
hook --ez aisheet true --es asrpartial "周四的物理挪到周五" --ez asrarmed false --ef asrlevel 0.85; burst listen 3
hook --ez asrstop true; sleep 1
recon think-in hook --ez aisheet true --es aibusy "正在想…"; burst think 1
recon think-out hook --es aibusy none; sleep 1
hook --ei mode 2; sleep 2
hook --ez aisheet true; sleep 2; adb shell input keyevent KEYCODE_BACK; sleep 2
recon dark-entry hook --ez aisheet true
burst dark-idle 2
hook --ez aisheet true --es asrpartial "周四的物理挪到周五" --ef asrlevel 0.85; burst dark-listen 3
hook --ez asrstop true; sleep 1
hook --ei mode 1; sleep 2
# 没有着色器的降级（API < 33 的样子）
hook --ez aisheet true --ez gemfallback true; burst fallback 3
kill $FA 2>/dev/null
adb logcat -d | grep -i "ZhishiGem\|RuntimeShader\|SkSL\|AGSL" > $O/gem-log.txt
adb logcat -d -b crash > $O/crash.txt
echo "gemshots done"
