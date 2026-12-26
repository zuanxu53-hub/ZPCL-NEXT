package dev.zpcl.nextlab;

import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;

/** 在 UI 线程为当前窗口令牌创建一个实例。触摸为绝对坐标单指左键，不模拟抓鼠相机。 */
public final class PojavGraphicsInput {
    private final long token;
    private int finger=-1, mouseBits;
    private double wheelX, wheelY;

    public PojavGraphicsInput(long token) { this.token=token; }

    public boolean onKey(KeyEvent event) {
        int key=glfwKey(event.getKeyCode());
        if (key<0 || (event.getAction()!=KeyEvent.ACTION_UP && event.getAction()!=KeyEvent.ACTION_DOWN)) return false;
        int action=event.getAction()==KeyEvent.ACTION_UP ? 0 : event.getRepeatCount()==0 ? 1 : 2;
        int mods=modifiers(event.getMetaState());
        if (!PojavGraphics.key(token,key,event.getScanCode(),action,mods)) return false;
        if (action!=0 && (mods&14)==0) {
            int ch=event.getUnicodeChar();
            if (printableBmp(ch)) PojavGraphics.character(token,ch,mods);
        }
        return true;
    }

    /** 传入与目标 Surface 同像素坐标系的 View 事件；缩放渲染视图时由宿主先换算。 */
    public boolean onMotion(MotionEvent e) {
        int action=e.getActionMasked();
        if (action==MotionEvent.ACTION_CANCEL) { clear(); return false; }
        int mods=modifiers(e.getMetaState());
        if (e.isFromSource(InputDevice.SOURCE_MOUSE)) {
            boolean accepted=PojavGraphics.cursor(token,e.getX(),e.getY());
            int now=e.getButtonState();
            for (int i=0; i<5; i++) {
                int bit=1<<i;
                if (((now^mouseBits)&bit)!=0) accepted|=PojavGraphics.button(token,i,(now&bit)!=0,mods);
            }
            mouseBits=now;
            if (action==MotionEvent.ACTION_SCROLL) {
                // V3 的客体环形队列用整数保存滚轮值，不丢弃每一个小数步进。
                wheelX+=e.getAxisValue(MotionEvent.AXIS_HSCROLL); wheelY+=e.getAxisValue(MotionEvent.AXIS_VSCROLL);
                int x=(int)wheelX, y=(int)wheelY;
                if (x!=0 || y!=0) { wheelX-=x; wheelY-=y; accepted|=PojavGraphics.scroll(token,x,y); }
            }
            return accepted;
        }
        if (!e.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)) return false;
        if (action==MotionEvent.ACTION_DOWN) {
            if (!PojavGraphics.cursor(token,e.getX(),e.getY()) || !PojavGraphics.button(token,0,true,mods)) return false;
            finger=e.getPointerId(0); return true;
        }
        if (finger<0) return false;
        int index=e.findPointerIndex(finger);
        if (index<0) return false;
        if (action==MotionEvent.ACTION_MOVE) return PojavGraphics.cursor(token,e.getX(index),e.getY(index));
        if (action==MotionEvent.ACTION_UP || (action==MotionEvent.ACTION_POINTER_UP && e.getActionIndex()==index)) {
            finger=-1; PojavGraphics.cursor(token,e.getX(index),e.getY(index));
            return PojavGraphics.button(token,0,false,mods);
        }
        return true;
    }

    /** 在失焦、暂停、窗口销毁时调用；不要让游戏保持按下状态。 */
    public void clear() { finger=-1; mouseBits=0; wheelX=wheelY=0; PojavGraphics.clearInput(token); }

    static boolean printableBmp(int ch) { return ch>=32 && ch<=0xffff && !Character.isISOControl(ch) && !Character.isSurrogate((char)ch); }

    static int modifiers(int meta) {
        int mods=0;
        if ((meta&(KeyEvent.META_SHIFT_ON|KeyEvent.META_SHIFT_LEFT_ON|KeyEvent.META_SHIFT_RIGHT_ON))!=0) mods|=1;
        if ((meta&(KeyEvent.META_CTRL_ON|KeyEvent.META_CTRL_LEFT_ON|KeyEvent.META_CTRL_RIGHT_ON))!=0) mods|=2;
        if ((meta&(KeyEvent.META_ALT_ON|KeyEvent.META_ALT_LEFT_ON|KeyEvent.META_ALT_RIGHT_ON))!=0) mods|=4;
        if ((meta&(KeyEvent.META_META_ON|KeyEvent.META_META_LEFT_ON|KeyEvent.META_META_RIGHT_ON))!=0) mods|=8;
        if ((meta&KeyEvent.META_CAPS_LOCK_ON)!=0) mods|=16;
        if ((meta&KeyEvent.META_NUM_LOCK_ON)!=0) mods|=32;
        return mods;
    }

    static int glfwKey(int k) {
        if (k>=KeyEvent.KEYCODE_A && k<=KeyEvent.KEYCODE_Z) return 65+k-KeyEvent.KEYCODE_A;
        if (k>=KeyEvent.KEYCODE_0 && k<=KeyEvent.KEYCODE_9) return 48+k-KeyEvent.KEYCODE_0;
        if (k>=KeyEvent.KEYCODE_F1 && k<=KeyEvent.KEYCODE_F12) return 290+k-KeyEvent.KEYCODE_F1;
        if (k>=KeyEvent.KEYCODE_NUMPAD_0 && k<=KeyEvent.KEYCODE_NUMPAD_9) return 320+k-KeyEvent.KEYCODE_NUMPAD_0;
        switch (k) {
            case KeyEvent.KEYCODE_SPACE: return 32;
            case KeyEvent.KEYCODE_APOSTROPHE: return 39;
            case KeyEvent.KEYCODE_COMMA: return 44;
            case KeyEvent.KEYCODE_MINUS: return 45;
            case KeyEvent.KEYCODE_PERIOD: return 46;
            case KeyEvent.KEYCODE_SLASH: return 47;
            case KeyEvent.KEYCODE_SEMICOLON: return 59;
            case KeyEvent.KEYCODE_EQUALS: return 61;
            case KeyEvent.KEYCODE_LEFT_BRACKET: return 91;
            case KeyEvent.KEYCODE_BACKSLASH: return 92;
            case KeyEvent.KEYCODE_RIGHT_BRACKET: return 93;
            case KeyEvent.KEYCODE_GRAVE: return 96;
            case KeyEvent.KEYCODE_ESCAPE: return 256;
            case KeyEvent.KEYCODE_ENTER: return 257;
            case KeyEvent.KEYCODE_TAB: return 258;
            case KeyEvent.KEYCODE_DEL: return 259;
            case KeyEvent.KEYCODE_INSERT: return 260;
            case KeyEvent.KEYCODE_FORWARD_DEL: return 261;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return 262;
            case KeyEvent.KEYCODE_DPAD_LEFT: return 263;
            case KeyEvent.KEYCODE_DPAD_DOWN: return 264;
            case KeyEvent.KEYCODE_DPAD_UP: return 265;
            case KeyEvent.KEYCODE_PAGE_UP: return 266;
            case KeyEvent.KEYCODE_PAGE_DOWN: return 267;
            case KeyEvent.KEYCODE_MOVE_HOME: return 268;
            case KeyEvent.KEYCODE_MOVE_END: return 269;
            case KeyEvent.KEYCODE_CAPS_LOCK: return 280;
            case KeyEvent.KEYCODE_SCROLL_LOCK: return 281;
            case KeyEvent.KEYCODE_NUM_LOCK: return 282;
            case KeyEvent.KEYCODE_SYSRQ: return 283;
            case KeyEvent.KEYCODE_BREAK: return 284;
            case KeyEvent.KEYCODE_NUMPAD_DOT: return 330;
            case KeyEvent.KEYCODE_NUMPAD_DIVIDE: return 331;
            case KeyEvent.KEYCODE_NUMPAD_MULTIPLY: return 332;
            case KeyEvent.KEYCODE_NUMPAD_SUBTRACT: return 333;
            case KeyEvent.KEYCODE_NUMPAD_ADD: return 334;
            case KeyEvent.KEYCODE_NUMPAD_ENTER: return 335;
            case KeyEvent.KEYCODE_NUMPAD_EQUALS: return 336;
            case KeyEvent.KEYCODE_SHIFT_LEFT: return 340;
            case KeyEvent.KEYCODE_CTRL_LEFT: return 341;
            case KeyEvent.KEYCODE_ALT_LEFT: return 342;
            case KeyEvent.KEYCODE_META_LEFT: return 343;
            case KeyEvent.KEYCODE_SHIFT_RIGHT: return 344;
            case KeyEvent.KEYCODE_CTRL_RIGHT: return 345;
            case KeyEvent.KEYCODE_ALT_RIGHT: return 346;
            case KeyEvent.KEYCODE_META_RIGHT: return 347;
            default: return -1; // 系统返回、音量、电源、Home 等交回 Android。
        }
    }
}
