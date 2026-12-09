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
# root（google_apis 镜像可以）：为了读 /data/anr 和给 App 发 SIGQUIT 取主线程栈；不行就退回 dropbox
adb root > /dev/null 2>&1; sleep 3; adb wait-for-device
ROOT=0; [ "$(adb shell id -u | tr -d '\r')" = 0 ] && ROOT=1; echo "adb root: $ROOT"
adb logcat -b all -c
# 整个过程的日志一直写进文件（步骤里会清 main 缓冲区，ANR 计数不能靠缓冲区）
adb logcat -b main,system,crash -v threadtime > shots/aicrash-all.txt 2>/dev/null &
LC=$!
adb install -r -g out/test-debug.apk || { echo "INSTALL FAILED"; exit 1; }
python3 tools/fake_ai.py 8766 > shots/aicrash-fake-ai.log 2>&1 < /dev/null &
FA=$!
mkdir -p shots/anr
anrdump() {  # /data/anr 的 trace（root）+ dropbox 里的 ANR 记录（不要 root），再把每份主线程栈顶打出来
  if [ $ROOT = 1 ]; then
    adb shell ls -l /data/anr > shots/anr/ls.txt 2>&1
    for f in $(adb shell ls /data/anr 2>/dev/null | tr -d '\r'); do adb shell cat "/data/anr/$f" > "shots/anr/$f.txt" 2>/dev/null; done
  fi
  adb shell dumpsys dropbox --print data_app_anr > shots/anr/dropbox-data_app_anr.txt 2>/dev/null
  for f in shots/anr/*.txt; do
    grep -q '^"main"' "$f" || continue
    echo "--- main thread, $(basename "$f"):"; awk '/^"main"/{p=1} p&&/^$/{exit} p' "$f" | sed -n 1,14p
  done
}
trap 'kill $FA $LC 2>/dev/null; adb logcat -d -b main,system,crash > shots/aicrash-logcat.txt 2>/dev/null' EXIT
sleep 1; adb reverse tcp:8766 tcp:8766
anrs() { grep -c "ANR in $P" shots/aicrash-all.txt; }
shown() { grep -c "Displayed $P/" shots/aicrash-all.txt; }
alive() { adb shell pidof $P > /dev/null 2>&1; }
# ---- 诊断：刚装好（还没编译）的冷启动，主线程在干什么 ----
# 启动后 2 秒、5 秒各给主进程发一次 SIGQUIT（ART 把所有线程的栈写进 /data/anr/trace_NN），再看「Displayed」用了多久
a0=$(anrs); d0=$(shown)
adb shell am start -n $P/$A --ez seed true --ez notour true > /dev/null 2>&1
for s in 2 5; do
  sleep $([ $s = 2 ] && echo 2 || echo 3)
  pid=$(adb shell pidof $P | tr -d '\r')
  if [ -n "$pid" ]; then
    if [ $ROOT = 1 ]; then adb shell kill -3 "$pid"; else adb shell run-as $P kill -3 "$pid" 2>/dev/null; fi
    echo "SIGQUIT at ${s}s -> pid $pid"
  fi
done
for i in $(seq 1 30); do [ "$(shown)" != "$d0" ] && break; sleep 1; done
sleep 8
echo "COLD START (before compile): $(grep "Displayed $P/" shots/aicrash-all.txt | tail -1 | sed 's/.*Displayed/Displayed/'), ANRs: $(( $(anrs) - a0 ))"
anrdump | tee shots/anr/main-stacks.txt
adb shell am force-stop $P
# 只是测试环境：模拟器上 adb 装的调试包没有预编译，冷启动特别慢；先 AOT 编译一下（不改 App）
t0=$(date +%s); adb shell cmd package compile -m speed -f $P | tr -d '\r'; echo "compile: $(( $(date +%s) - t0 ))s"
# ---- 冷启动：起来之前（AI 面板第一次出现之前）的 ANR 只记下来、重新打开再试；之后任何 ANR 都算失败 ----
# 起来 = 出现 Displayed、App 在前台、进程活着，并且之后 10 秒内没有新的 ANR
COLD=0
up() {
  for t in 1 2 3 4 5 6; do
    local a1 d1; a1=$(anrs); d1=$(shown)
    hook --ez seed true --ez notour true
    for i in $(seq 1 40); do [ "$(shown)" != "$d1" ] && break; sleep 1; done
    sleep 10
    if [ "$(anrs)" = "$a1" ] && alive && fg; then
      echo "cold start ok (try $t): $(grep "Displayed $P/" shots/aicrash-all.txt | tail -1 | sed 's/.*Displayed/Displayed/')"; return 0
    fi
    COLD=$((COLD + $(anrs) - a1))
    echo "AICRASH: cold start try $t not up (ANRs so far during cold start: $COLD, alive: $(alive && echo yes || echo no)) - tolerated, relaunching"
    adb shell am force-stop $P; sleep 5
  done
  return 1
}
up || { echo "AICRASH: app never came up after 6 cold starts"; anrdump; exit 1; }
# 把假接口写进「AI 设置」，确认写进去了（AI configured）再往下
ok=0
for t in 1 2 3; do
  adb logcat -b main -c; hook --es aifake http://127.0.0.1:8766 --ez notour true
  if aiwait "AI configured"; then ok=1; break; fi
done
[ $ok = 1 ] || { echo "AICRASH: could not configure the fake AI"; exit 1; }
step() {  # step 名字 钩子参数…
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
  echo "== $n: $(grep -c 'AISAY DONE' shots/aicrash-$n.txt) done, crashes so far: $(adb logcat -d -b crash | grep -c 'FATAL EXCEPTION'), ANRs since panel up: $(( $(anrs) - AUP )), top: $(adb shell dumpsys activity activities 2>/dev/null | grep -m1 -E 'topResumedActivity|mResumedActivity' | tr -s ' ')"
  # 步骤没完成：把 App / 系统相关的日志打出来
  grep -q "AISAY DONE" "shots/aicrash-$n.txt" || adb logcat -d -b main,system,crash | grep -iE "zhishi|AndroidRuntime|ActivityManager|ActivityTaskManager|DEBUG" | tail -40
}
hook --ez aireset true --ez aisheet true; sleep 3
# AI 面板第一次出现：从这里起任何 ANR 都算失败
fg && alive || { echo "AICRASH: app gone right after opening the AI panel"; BAD=1; }
AUP=$(anrs); adb exec-out screencap -p > shots/aicrash-0-panel.png; echo "AI panel up (cold-start ANRs tolerated before this: $COLD)"
step 1-first-question --es aisay "明天有什么课？"
step 2-change --es aisay "周三第5-6节加一门机器学习，顺便提醒我预习"
step 3-new-convo-change --ez aireset true --es aisay "周三第5-6节加一门机器学习，顺便提醒我预习"
step 4-question --es aisay "明天有什么课？"
# 语音输入会用哪个识别（只记录，不影响结果）
adb logcat -d -b main,system,crash >> shots/aicrash-logcat-steps.txt 2>/dev/null
adb logcat -b main -c; hook --ez asrengine true; sleep 3; adb logcat -d -s ZhishiTest | grep "VOICE engine" | tee shots/aicrash-voice-engine.txt
adb logcat -d -b crash > shots/aicrash-crash.txt
echo "ANRs of the app: $(anrs) total, $COLD during cold start (tolerated), $(( $(anrs) - AUP )) after the AI panel was up"
anrdump > shots/anr/main-stacks-end.txt
if grep -q "FATAL EXCEPTION" shots/aicrash-crash.txt; then echo "AICRASH: APP CRASHED"; sed -n 1,40p shots/aicrash-crash.txt; exit 1; fi
[ $(( $(anrs) - AUP )) -gt 0 ] && { echo "AICRASH: ANR after the AI panel was up"; grep -A3 "ANR in $P" shots/aicrash-all.txt | tail -12; exit 1; }
[ "${BAD:-0}" = 1 ] && { echo "AICRASH: AI replied with errors or the panel was not on screen"; exit 1; }
grep -q "AISAY CARD" shots/aicrash-2-change.txt || { echo "AICRASH: step 2 made no change card"; exit 1; }
for n in 1-first-question 2-change 3-new-convo-change 4-question; do grep -q "AISAY DONE" shots/aicrash-$n.txt || { echo "AICRASH: step $n never finished"; exit 1; }; done
echo "AICRASH: OK, no crash"
