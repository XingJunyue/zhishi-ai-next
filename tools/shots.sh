#!/usr/bin/env bash
# 知时 AI Next 的截图巡游（模拟器上跑）：装上调试版，放示例课表 / 待办，把每个主要页面截一张，
# AI 部分接本机假接口 tools/fake_ai.py（不是真模型）：空闲、对话、改动回执、对话记录；再截一遍深色。
# 只截图和查闪退，不做细的断言；结果在 shots/，CI 作为 artifact「shots」上传。
set -u
P=com.zhishi.timetable.ai.next
A=com.zhishi.timetable.MainActivity
mkdir -p shots
anr() { adb shell dumpsys window 2>/dev/null | grep -qi "not responding"; }
shot() {
  sleep "${2:-3}"
  if anr; then adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS > /dev/null 2>&1; sleep 2; fi
  adb exec-out screencap -p > "shots/$1.png"
}
go() { adb shell am start -n $P/$A --es open "$@" > /dev/null; }
hook() { adb shell am start -n $P/$A "$@" > /dev/null; }
tapDesc() {
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
  local b; b=$(adb shell cat /sdcard/ui.xml | tr '>' '\n' | grep -F "content-desc=\"$1\"" | head -1 | sed -nE 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/p')
  if [ -n "$b" ]; then local x1 y1 x2 y2; read -r x1 y1 x2 y2 <<< "$b"; adb shell input tap $(( (x1+x2)/2 )) $(( (y1+y2)/2 )); else echo "tapDesc: '$1' not found"; fi
}
aiwait() { for i in $(seq 1 40); do sleep 1; adb logcat -d -s ZhishiTest | grep -q "$1" && return 0; done; echo "timeout waiting for $1"; return 1; }

adb wait-for-device
for i in $(seq 1 90); do [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = "1" ] && break; sleep 2; done
adb shell settings put global hide_error_dialogs 1
adb shell settings put system screen_off_timeout 1800000
adb shell svc power stayon true
sleep 15
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS > /dev/null 2>&1
adb shell input keyevent KEYCODE_WAKEUP

adb logcat -c
adb install -r -g out/test-debug.apk || { echo "INSTALL FAILED"; exit 1; }
hook --ez seed true; sleep 6
hook --es setlang zh; sleep 10
for i in $(seq 1 20); do adb shell pidof $P > /dev/null && break; sleep 1; done
hook --ez seed true --ei mode 1; sleep 4

# 日常页面（浅色）
go table:0; shot 01-table 5
go todo; shot 02-todo 3
go calendar; shot 03-calendar 3
go me; shot 04-me 3
adb shell input swipe 540 1700 540 600 400; shot 04-me-b 2
go widget; shot 05-widget 4
go table:8; shot 06-import-sheet 3
adb shell input keyevent KEYCODE_BACK; sleep 1
go todo:1; shot 07-todo-new 3
adb shell input keyevent KEYCODE_BACK; sleep 1
go table:4; shot 08-course-edit 3
adb shell input keyevent KEYCODE_BACK; sleep 1

# AI（假接口）
python3 tools/fake_ai.py 8766 2> shots/fake-ai.log &
FA=$!
sleep 1
adb reverse tcp:8766 tcp:8766
go table:0; sleep 1
hook --ez aireset true; sleep 1
tapDesc "AI 助手"; shot 10-ai-idle-unconfigured 3
adb shell input keyevent KEYCODE_BACK; sleep 1
hook --es aifake http://127.0.0.1:8766; sleep 1
hook --ez aisheet true; shot 11-ai-idle 3
adb logcat -c
hook --ez aireset true --es aisay "周三第5-6节加一门机器学习，顺便提醒我预习"
aiwait "AISAY DONE"; shot 12-ai-receipt 3
adb logcat -d -s ZhishiTest | grep "AISAY" > shots/ai.txt
adb logcat -c
hook --es aisay "明天有什么课？"; aiwait "AISAY DONE"; shot 13-ai-answer 3
adb shell input keyevent KEYCODE_BACK; sleep 1
go table:0; shot 14-table-after-ai 3
go ai_history; shot 15-ai-history 3
go ai_convo:1; shot 16-ai-convo-page 3
go ai_settings; shot 17-ai-settings 3
adb shell input swipe 540 1800 540 300 400; shot 17-ai-settings-b 2
adb shell input swipe 540 1800 540 300 400; shot 17-ai-settings-c 2
hook --ez asrdialog true; shot 18-voice-dialog 3
adb shell input keyevent KEYCODE_BACK; sleep 1
hook --ez aisheet true --es asrpartial "周四的物理挪到周五" --ez asrarmed false; shot 19-ai-listening 3
hook --ez asrstop true; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 1

# 深色
hook --ei mode 2; sleep 2
go table:0; shot 20-dark-table 4
go todo; shot 21-dark-todo 3
go calendar; shot 22-dark-calendar 3
go me; shot 23-dark-me 3
hook --ez aisheet true; shot 24-dark-ai 3
adb shell input keyevent KEYCODE_BACK; sleep 1
go ai_history; shot 25-dark-history 3
hook --ei mode 1; sleep 1

kill $FA 2>/dev/null
adb logcat -d -b crash > shots/crash.txt
if grep -q "$P" shots/crash.txt; then echo "CRASH:"; cat shots/crash.txt; exit 1; fi
echo "shots done"
