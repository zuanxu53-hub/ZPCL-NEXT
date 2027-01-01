"""从已锁定的 Pojav V3 原件抽取可独立使用的队列、事件和 JNI 回调。"""
from hashlib import sha256
from pathlib import Path
import sys

src = Path(__file__).resolve().parent / 'upstream/input_bridge_v3.c'
raw = src.read_bytes()
if sha256(raw).hexdigest() != '787bb16ce92282477c123464cdaf5e535300f17d72cfeb51b3e0ca9306996024':
    raise SystemExit('Pojav input_bridge_v3.c: SHA-256 mismatch')
lines = raw.decode('utf-8').splitlines(keepends=True)
# 不包含 Android/HotSpot 加载钩子、Android 类注册、剪贴板和裸数组写入接口。
ranges = [(28, 33), (89, 196), (230, 243), (308, 318), (324, 334),
          (347, 377), (382, 395), (400, 409), (415, 427), (433, 441), (543, 556)]
part = '\n'.join(''.join(lines[a-1:b]) for a, b in ranges)
# Android 生产队列只在 JVM 轮询开始时移交；不在 UI 线程写客体 direct buffer。
part = part.replace('void pojavStartPumping()', 'static void upstream_start_pump(void)')
part = part.replace('void pojavPumpEvents(void* window)', 'static void upstream_pump(void* window)')
part = part.replace('void pojavStopPumping()', 'static void upstream_stop_pump(void)')
# 与同一提交的 Java GLFW 配对：注册器返回新回调；不通过 void** 混叠函数指针。
part = part.replace('    void** oldCallback = (void**) &pojav_environ->GLFW_invoke_##NAME; \\\n', '')
part = part.replace('return (jlong) (uintptr_t) *oldCallback;', 'return callbackptr;')
part = part.replace('if(pojav_environ->shouldUpdateMouse) {',
                    'if(pojav_environ->shouldUpdateMouse && pojav_environ->GLFW_invoke_CursorPos) {')
# 抓鼠时坐标可为负且会不断累积。保留双精度，不让 floor 把负向微移提前变成一整格。
sig = 'void critical_send_cursor_pos(jfloat x, jfloat y)'
assert part.count(sig) == 1
part = part.replace(sig, 'static void critical_send_cursor_pos(double x, double y)')
for axis in ('cursorX', 'cursorY'):
    pos = 'pojav_environ->' + axis
    rounded = 'floor(' + pos + ')'
    assert part.count(rounded) == 1
    part = part.replace(rounded, '(pojav_environ->isGrabbing ? ' + pos + ' : ' + rounded + ')')
# V3 写入了 CURSOR_ENTER，但原来的 pump 缺少对应分支。
needle = 'case EVENT_TYPE_CHAR:'
assert part.count(needle) == 1
part = part.replace(needle, 'case EVENT_TYPE_CURSOR_ENTER:\n'
    '                if (pojav_environ->GLFW_invoke_CursorEnter) pojav_environ->GLFW_invoke_CursorEnter(window, event.i1);\n'
    '                break;\n            ' + needle)
# GLFW 最后一个键可能在该提交的 317 字节 direct buffer 之外；按 JVM 实际容量处理。
needle = 'pojav_environ->keyDownBuffer[max(0, key-31)] = (jbyte) action;'
assert part.count(needle) == 1
part = part.replace(needle, 'if (max(0, key-31) < next_key_capacity) ' + needle)
Path(sys.argv[1]).write_bytes(('/* PojavLauncher LGPL-3.0; 见 extract_input.py */\n' + part).encode('utf-8'))
