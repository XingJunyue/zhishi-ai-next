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
  # App 不在前台了（闪退 / 被杀）：记下来，把最近的日志存一份
  if ! adb shell dumpsys activity activities 2>/dev/null | grep -E "topResumedActivity|mResumedActivity" | grep -q "$P"; then
    echo "APP NOT IN FOREGROUND at $1" | tee -a shots/checks.txt
    adb logcat -d -b crash,main -t 600 > "shots/log-gone-$1.txt" 2>/dev/null
  fi
}
go() { adb shell am start -n $P/$A --es open "$@" > /dev/null; }
hook() { adb shell am start -n $P/$A "$@" > /dev/null; }
tapDesc() {
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
  local b; b=$(adb shell cat /sdcard/ui.xml | tr '>' '\n' | grep -F "content-desc=\"$1\"" | head -1 | sed -nE 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/p')
  if [ -n "$b" ]; then local x1 y1 x2 y2; read -r x1 y1 x2 y2 <<< "$b"; adb shell input tap $(( (x1+x2)/2 )) $(( (y1+y2)/2 )); else echo "tapDesc: '$1' not found"; fi
}
tapText() {
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
  local b; b=$(adb shell cat /sdcard/ui.xml | tr '>' '\n' | grep -F "text=\"$1" | head -1 | sed -nE 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/p')
  if [ -n "$b" ]; then local x1 y1 x2 y2; read -r x1 y1 x2 y2 <<< "$b"; adb shell input tap $(( (x1+x2)/2 )) $(( (y1+y2)/2 )); else echo "tapText: '$1' not found"; fi
}
onScreen() { adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1; adb shell cat /sdcard/ui.xml | grep -qF "$1"; }
# 检查失败只记下来（shots 不挡发布），最后打出来
JWF=0
check() { if "$@"; then :; else echo "CHECK FAILED: $*" | tee -a shots/checks.txt; JWF=1; fi; }
aiwait() { for i in $(seq 1 40); do sleep 1; adb logcat -d -s ZhishiTest | grep -q "$1" && return 0; done; echo "timeout waiting for $1"; return 1; }

adb wait-for-device
for i in $(seq 1 90); do [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = "1" ] && break; sleep 2; done
adb shell settings put global hide_error_dialogs 1
adb shell settings put system screen_off_timeout 1800000
adb shell svc power stayon true
sleep 15
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS > /dev/null 2>&1
# 和 aicrash.sh 一样：模拟器刚开机时 GMS 等把 CPU 占满，App 冷启动会被判 ANR（hide_error_dialogs 会直接杀进程）。等负载降下来，最多 4 分钟
for i in $(seq 1 48); do l=$(adb shell cat /proc/loadavg | cut -d' ' -f1); echo "load $l"; awk "BEGIN{exit !($l < 6)}" && break; sleep 5; done
adb shell input keyevent KEYCODE_WAKEUP

adb logcat -b all -c
adb install -r -g out/test-debug.apk || { echo "INSTALL FAILED"; exit 1; }
# 只是测试环境：adb 装的调试包没有预编译，模拟器上冷启动特别慢；先 AOT 编译（不改 App）
adb shell cmd package compile -m speed -f $P > /dev/null 2>&1
: > shots/checks.txt
# 先放示例数据、换成中文（和以前一样：模拟器刚装好时第一次启动最稳），再用 fresh 回到「刚装好」的样子截新手引导七页
# 第一次冷启动：等它真的起来（Displayed + 进程活着 + 在前台）；起来之前的 ANR 只记下来、重新打开，最多 6 次
for t in 1 2 3 4 5 6; do
  hook --ez seed true
  for i in $(seq 1 40); do adb logcat -d -b system | grep -q "Displayed $P/" && break; sleep 1; done
  sleep 8
  if adb shell pidof $P > /dev/null && adb shell dumpsys activity activities 2>/dev/null | grep -E "topResumedActivity|mResumedActivity" | grep -q "$P"; then echo "cold start ok (try $t)"; break; fi
  echo "cold start try $t: app not up (ANR during cold start?), relaunching" | tee -a shots/checks.txt
  adb shell am force-stop $P; adb logcat -b system -c; sleep 5
done
hook --es setlang zh; sleep 10
for i in $(seq 1 20); do adb shell pidof $P > /dev/null && break; sleep 1; done
sleep 3
hook --ez fresh true --es tour first --ei tourpage 1; shot 00-onb-1-hello 4
for n in 2 3 4 5 6 7; do hook --es tour first --ei tourpage $n; shot "00-onb-$n" 3; done
adb logcat -d -s ZhishiTest | grep "TOUR page" > shots/onboarding.txt
check grep -q "TOUR page 7 ready" shots/onboarding.txt
# 第 2 页「现在导入」：引导收起，导入菜单 +「继续新手引导」
hook --es tour first --ei tourpage 2; sleep 3
tapDesc "现在导入"; shot 00-onb-leave-import 3
adb shell input keyevent KEYCODE_BACK; sleep 1; shot 00-onb-resume-pill 2
check onScreen "继续新手引导"
tapText "继续新手引导"; shot 00-onb-resumed 3
tapDesc "跳过"; sleep 2
# 第一次进课表的小提示（空课表）
shot 00-table-tip-empty 2
check onScreen "课表小提示"
tapText "知道了"; sleep 1
# 英文的新手引导（看文案长度）
hook --es setlang en; sleep 10
for i in $(seq 1 20); do adb shell pidof $P > /dev/null && break; sleep 1; done
hook --es tour first --ei tourpage 1; shot 00-onb-en-1 4
hook --es tour first --ei tourpage 3; shot 00-onb-en-3 3
hook --es tour first --ei tourpage 4; shot 00-onb-en-4 3
hook --es setlang zh; sleep 10
for i in $(seq 1 20); do adb shell pidof $P > /dev/null && break; sleep 1; done
sleep 3
hook --ez seed true --ei mode 1; sleep 4
# 新功能（老用户升级后看到的）
hook --es tour new; shot 00-whatsnew-1 3
hook --es tour none; sleep 1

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
hook --es tipreset ai --ez aisheet true; shot 11-ai-idle-tip 3
check onScreen "知道了"
tapText "知道了"; sleep 1
hook --ez aisheet true; shot 11-ai-idle 3
adb logcat -b main -c
hook --ez aireset true --es aisay "周三第5-6节加一门机器学习，顺便提醒我预习"
aiwait "AISAY DONE"; shot 12-ai-receipt 3
adb logcat -d -s ZhishiTest | grep "AISAY" > shots/ai.txt
adb logcat -b main -c
hook --es aisay "明天有什么课？"; aiwait "AISAY DONE"; shot 13-ai-answer 3
adb shell input keyevent KEYCODE_BACK; sleep 1
go table:0; shot 14-table-after-ai 3
go ai_history; shot 15-ai-history 3
go ai_convo:1; shot 16-ai-convo-page 3
hook --es aiprofile "DeepSeek·备用"; sleep 1
go ai_settings; shot 17-ai-settings 3
adb shell input swipe 540 1800 540 300 400; shot 17-ai-settings-b 2
adb shell input swipe 540 1800 540 300 400; shot 17-ai-settings-c 2
hook --es aiedit "DeepSeek·备用"; shot 17-ai-profile-edit 3
adb shell input keyevent KEYCODE_BACK; sleep 1
hook --ez asrdialog true; shot 18-voice-dialog 3
adb shell input keyevent KEYCODE_BACK; sleep 1
hook --ez aisheet true --es asrpartial "周四的物理挪到周五" --ez asrarmed false; shot 19-ai-listening 3
hook --ez asrstop true; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 1

# AI 帮我找课表（本机假教务 tools/fake_jw.py + fake_ai.py 的剧本；不是真学校，也不是真模型）
#  登录页上直接导入失败 →「AI 帮我找课表」→ 一次性说明 → AI 想点密码框、想输入都被代码拦下 → 要用户自己登录；
#  用户登录（钩子代表用户自己填）→ 再导入失败 → AI：读页 → 点错 → 返回 → 滚动 → 点「我的课表」→ 读 → 截图 → JSON → 导入预览；再跑一次点「停止」。
python3 tools/fake_jw.py 8767 2> shots/fake-jw.log &
FJ=$!
sleep 1; adb reverse tcp:8767 tcp:8767
jwwait() { for i in $(seq 1 ${2:-90}); do sleep 1; adb logcat -d -s ZhishiTest | grep -q "$1" && return 0; done; echo "timeout waiting for $1"; return 1; }
jwdirect() { adb logcat -b main -c; tapText "导入课表"; jwwait "JW fail\|JW parsed" 40 || true; adb logcat -d -s ZhishiTest | grep "JW " >> shots/jwai.txt; }
hook --es aifake http://127.0.0.1:8766 --ez jwaireset true; sleep 1
go table:0; sleep 1
hook --es open table:6 --es jwkind qz --es jwurl http://127.0.0.1:8767/login.html; shot 30-jwai-login 8
jwdirect; shot 31-jwai-direct-fail 2
check onScreen "AI 帮我找课表"
tapDesc "AI 帮我找课表"; shot 32-jwai-consent 2
check onScreen "同意并开始"
adb logcat -b main -c
tapText "同意并开始"
jwwait "JWAI END" 60; shot 33-jwai-needlogin 2
adb logcat -d -s ZhishiTest | grep "JWAI" | tee -a shots/jwai.txt > shots/jwai-a.txt
check grep -q "JWAI STEP 1 read_page" shots/jwai-a.txt
check grep -q "JWAI STEP 1 click .*refused" shots/jwai-a.txt
check grep -q "JWAI STEP 1 type_text .*refused" shots/jwai-a.txt
check grep -q "JWAI END NeedLogin" shots/jwai-a.txt
check bash -c '! grep -q "home.html" shots/fake-jw.log'
adb logcat -b main -c
adb shell am broadcast -n $P/com.zhishi.timetable.TestHookReceiver --ez jwfakelogin true > /dev/null; jwwait "JWAI fakelogin .ok" 10; sleep 4
shot 34-jwai-home 1
jwdirect
tapDesc "AI 帮我找课表"; sleep 1
check bash -c '! (adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1; adb shell cat /sdcard/ui.xml | grep -qF "同意并开始")'
sleep 8; shot 35-jwai-progress 0
check onScreen "AI 正在找课表"
jwwait "JWAI END" 90; sleep 2; shot 36-jwai-preview 1
adb logcat -d -s ZhishiTest | grep "JWAI" | tee -a shots/jwai.txt > shots/jwai-b.txt
for want in "STEP 2 click 通知公告" "STEP 4 back" "STEP 5 scroll down" "STEP 7 click 我的课表" "STEP 9 screenshot" "END Found n=6 steps=9"; do
  check grep -qF "JWAI $want" shots/jwai-b.txt
done
check grep -q "kb.html" shots/fake-jw.log
check onScreen "识别到 6 节课"
tapText "导入 6 节"; sleep 3; shot 37-jwai-imported 1
adb logcat -b main -c; hook --ez aistate true; sleep 2
adb logcat -d -s ZhishiTest | grep "AISTATE" | tail -1 >> shots/jwai.txt
check grep -q "操作系统@1" shots/jwai.txt
adb shell input keyevent KEYCODE_BACK; sleep 1
go table:0; sleep 1
hook --es open table:6 --es jwkind qz --es jwurl http://127.0.0.1:8767/home.html; sleep 8
jwdirect
adb logcat -b main -c; tapDesc "AI 帮我找课表"; sleep 5; shot 38-jwai-running 0; tapText "停止"; sleep 2; shot 39-jwai-stopped 1
adb logcat -d -s ZhishiTest | grep "JWAI" >> shots/jwai.txt
check bash -c 'grep -q "JWAI STOP" shots/jwai.txt'
check onScreen "已停止"
kill $FJ 2>/dev/null
adb shell input keyevent KEYCODE_BACK; sleep 1
go table:0; sleep 1

# 深色
hook --ei mode 2; sleep 2
go table:0; shot 20-dark-table 4
go todo; shot 21-dark-todo 3
go calendar; shot 22-dark-calendar 3
go me; shot 23-dark-me 3
hook --ez aisheet true; shot 24-dark-ai 3
adb shell input keyevent KEYCODE_BACK; sleep 1
go ai_history; shot 25-dark-history 3
go ai_settings; shot 26-dark-ai-settings 3
hook --es aiedit "DeepSeek·备用"; shot 26-dark-ai-profile-edit 3
adb shell input keyevent KEYCODE_BACK; sleep 1
hook --ei mode 1; sleep 1

kill $FA 2>/dev/null
echo "checks: $([ $JWF = 0 ] && echo all passed || echo some failed, see shots/checks.txt)"; cat shots/checks.txt
adb logcat -d -b crash > shots/crash.txt
if grep -q "$P" shots/crash.txt; then echo "CRASH:"; cat shots/crash.txt; exit 1; fi
echo "shots done"
