#!/usr/bin/env bash
# AI 助手发消息闪退的复现（模拟器上跑，假接口 tools/fake_ai.py）：空对话里发第一句、改课、问答、新对话再发。
# 任何一步 App 闪退（logcat crash 缓冲区里有 FATAL EXCEPTION）就失败，退出码 1。
set -u
P=com.zhishi.timetable.ai.next
A=com.zhishi.timetable.MainActivity
mkdir -p shots
hook() { adb shell am start -n $P/$A "$@" > /dev/null 2>&1; }
fg() { adb shell dumpsys activity activities 2>/dev/null | grep -E "topResumedActivity|mResumedActivity" | grep -q "$P"; }
# App 不在前台（模拟器刚开机时 GMS 很忙，偶尔会被挤到后台）：从桌面图标重新打开，最多试 5 次
front() { for k in 1 2 3 4 5; do fg && return 0; adb shell monkey -p $P -c android.intent.category.LAUNCHER 1 > /dev/null 2>&1; sleep 3; done; fg; }
aiwait() { for i in $(seq 1 40); do sleep 1; adb logcat -d -s ZhishiTest | grep -q "$1" && return 0; done; echo "timeout waiting for $1"; return 1; }
adb wait-for-device
for i in $(seq 1 90); do [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = "1" ] && break; sleep 2; done
adb shell settings put global hide_error_dialogs 1
adb shell svc power stayon true
sleep 10
# 模拟器刚开机时 GMS 等把 CPU 占满（负载 25+），App 主线程拿不到时间片会被判 ANR，
# 而 hide_error_dialogs 会让系统直接杀掉进程（没有 crash 日志）。等负载降下来再开始，最多等 4 分钟。
for i in $(seq 1 48); do l=$(adb shell cat /proc/loadavg | cut -d' ' -f1); echo "load $l"; awk "BEGIN{exit !($l < 6)}" && break; sleep 5; done
adb shell input keyevent KEYCODE_WAKEUP
adb logcat -b all -c
adb install -r -g out/test-debug.apk || { echo "INSTALL FAILED"; exit 1; }
python3 tools/fake_ai.py 8766 > shots/aicrash-fake-ai.log 2>&1 < /dev/null &
FA=$!
trap 'kill $FA 2>/dev/null; adb logcat -d -b main,system,crash > shots/aicrash-logcat.txt 2>/dev/null' EXIT
sleep 1; adb reverse tcp:8766 tcp:8766
# 不换语言（换语言会重启进程，模拟器上冷启动不稳）；假接口按用户发的中文匹配，和界面语言无关
hook --ez seed true --ez notour true; sleep 8
front
# 把假接口写进「AI 设置」，确认写进去了（AI configured）再往下
ok=0
for t in 1 2 3; do
  adb logcat -b main -c; hook --es aifake http://127.0.0.1:8766 --ez notour true
  if aiwait "AI configured"; then ok=1; break; fi
done
[ $ok = 1 ] || { echo "AICRASH: could not configure the fake AI"; exit 1; }
anrs() { adb logcat -d -b main,system | grep -c "ANR in $P"; }
step() {  # step 名字 钩子参数…；没完成、没闪退、但期间有 ANR（系统太忙）时重试一次
  local n=$1; shift
  local a0 b0=${BAD:-0}; a0=$(anrs)
  step1 "$n" "$@"
  if ! grep -q "AISAY DONE" "shots/aicrash-$n.txt" && [ "$(adb logcat -d -b crash | grep -c 'FATAL EXCEPTION')" = 0 ] && [ "$(anrs)" != "$a0" ]; then
    echo "AICRASH: step $n hit an ANR (no crash), load $(adb shell cat /proc/loadavg | cut -d' ' -f1); retrying once"
    adb logcat -d -b main,system | grep -A3 "ANR in $P" | tail -8
    sleep 20; BAD=$b0; step1 "$n" "$@"
  fi
}
step1() {
  local n=$1; shift
  adb logcat -d -b main,system,crash >> shots/aicrash-logcat-steps.txt 2>/dev/null
  adb logcat -b main -c
  front || echo "AICRASH: app not in foreground before step $n"
  hook "$@"; aiwait "AISAY DONE" || true
  sleep 3
  adb logcat -d -s ZhishiTest | grep "AISAY" > "shots/aicrash-$n.txt"
  # 假接口没接上（回的是「还没设置 AI 接口」之类的错误）也算失败：这个测试要走真正的发消息 → 回复 / 改动
  if grep -q "AISAY ERROR" "shots/aicrash-$n.txt"; then echo "AICRASH: step $n got an error reply"; cat "shots/aicrash-$n.txt"; BAD=1; fi
  adb exec-out screencap -p > "shots/aicrash-$n.png"
  # 面板要真的在屏幕上（不在前台就没有重组，测不到闪退）
  fg || { echo "AICRASH: app not in foreground after step $n"; BAD=1; }
  echo "== $n: $(grep -c 'AISAY DONE' shots/aicrash-$n.txt) done, crashes so far: $(adb logcat -d -b crash | grep -c 'FATAL EXCEPTION'), top: $(adb shell dumpsys activity activities 2>/dev/null | grep -m1 -E 'topResumedActivity|mResumedActivity' | tr -s ' ')"
  # 步骤没完成：把 App / 系统相关的日志打出来
  grep -q "AISAY DONE" "shots/aicrash-$n.txt" || adb logcat -d -b main,system,crash | grep -iE "zhishi|AndroidRuntime|ActivityManager|ActivityTaskManager|DEBUG" | tail -40
}
hook --ez aireset true --ez aisheet true; sleep 3
step 1-first-question --es aisay "明天有什么课？"
step 2-change --es aisay "周三第5-6节加一门机器学习，顺便提醒我预习"
step 3-new-convo-change --ez aireset true --es aisay "周三第5-6节加一门机器学习，顺便提醒我预习"
step 4-question --es aisay "明天有什么课？"
# 语音输入会用哪个识别（只记录，不影响结果）
adb logcat -d -b main,system,crash >> shots/aicrash-logcat-steps.txt 2>/dev/null
adb logcat -b main -c; hook --ez asrengine true; sleep 3; adb logcat -d -s ZhishiTest | grep "VOICE engine" | tee shots/aicrash-voice-engine.txt
adb logcat -d -b crash > shots/aicrash-crash.txt
echo "ANRs of the app during the run: $(anrs)"
if grep -q "FATAL EXCEPTION" shots/aicrash-crash.txt; then echo "AICRASH: APP CRASHED"; sed -n 1,40p shots/aicrash-crash.txt; exit 1; fi
[ "${BAD:-0}" = 1 ] && { echo "AICRASH: AI replied with errors or the panel was not on screen"; exit 1; }
grep -q "AISAY CARD" shots/aicrash-2-change.txt || { echo "AICRASH: step 2 made no change card"; exit 1; }
for n in 1-first-question 2-change 3-new-convo-change 4-question; do grep -q "AISAY DONE" shots/aicrash-$n.txt || { echo "AICRASH: step $n never finished"; exit 1; }; done
echo "AICRASH: OK, no crash"
