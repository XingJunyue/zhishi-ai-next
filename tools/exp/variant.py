# 实验用：按变体改构建脚本 / 代码（只在 aicrash-exp 工作流里用，不进正式代码）
import sys, re
v = sys.argv[1]
def sub(path, a, b, count=1):
    s = open(path).read(); assert a in s, (path, a); open(path, "w").write(s.replace(a, b, count))
if v == "bom":
    sub("app/build.gradle.kts", 'compose-bom:2024.09.03', 'compose-bom:2025.02.00')
elif v == "k2":
    sub("build.gradle.kts", 'id("org.jetbrains.kotlin.android") version "1.9.22" apply false',
        'id("org.jetbrains.kotlin.android") version "2.0.21" apply false\n    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21" apply false')
    sub("app/build.gradle.kts", 'id("org.jetbrains.kotlin.android")\n', 'id("org.jetbrains.kotlin.android")\n    id("org.jetbrains.kotlin.plugin.compose")\n')
    sub("app/build.gradle.kts", '    composeOptions { kotlinCompilerExtensionVersion = "1.5.8" }\n', '')
elif v == "noscroll":
    sub("app/src/main/java/com/zhishi/timetable/AiSheet.kt",
        'LaunchedEffect(items.size, AiChat.busy.value, Voice.active) { if (items.isNotEmpty()) { delay(50); list.animateScrollToItem(list.layoutInfo.totalItemsCount.coerceAtLeast(1) - 1) } }', '')
print("variant", v, "applied")
