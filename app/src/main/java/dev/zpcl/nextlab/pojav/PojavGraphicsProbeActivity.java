package dev.zpcl.nextlab;

import android.app.Activity;
import android.os.Bundle;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 仅为手工 Android 窗口验收，不启动客体 JVM，也不注册为导出组件。 */
public final class PojavGraphicsProbeActivity extends Activity implements SurfaceHolder.Callback {
    private final ExecutorService render = Executors.newSingleThreadExecutor();
    private TextView status;
    private Button swap;
    private long token, revision;
    private boolean reversed, closed;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout body=new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        status=new TextView(this);
        status.setText("GLES 窗口自检（不启动 Minecraft）：等待 Surface。");
        body.addView(status);
        SurfaceView view=new SurfaceView(this);
        view.setContentDescription("GLES 自检画面，应显示蓝色和橙色两个半屏");
        view.getHolder().addCallback(this);
        body.addView(view,new LinearLayout.LayoutParams(-1,0,1));
        swap=new Button(this);
        swap.setText("交换两侧颜色"); swap.setEnabled(false);
        swap.setOnClickListener(v -> { reversed=!reversed; draw(); });
        body.addView(swap);
        Button exit=new Button(this);
        exit.setText("返回"); exit.setOnClickListener(v -> finish()); body.addView(exit);
        setContentView(body);
    }

    @Override public void surfaceCreated(SurfaceHolder holder) {
        if (closed) return;
        status.setText("等待窗口尺寸。");
    }

    @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        if (closed || width<=0 || height<=0) return;
        try {
            if (token==0) token=PojavGraphics.nativeBind(holder.getSurface());
            if (token==0) { status.setText("未绑定 ANativeWindow，没有测试帧。"); return; }
            PojavGraphics.resize(token,width,height);
            swap.setEnabled(true); draw();
        } catch (LinkageError e) {
            status.setText("图形库或 JNI 入口不可用："+e.getClass().getSimpleName());
            swap.setEnabled(false);
        }
    }

    private void draw() {
        final long id=token, request=++revision;
        final boolean reverse=reversed;
        if (id==0 || closed) return;
        swap.setEnabled(false); status.setText("正在回读两个像素并交换窗口缓冲。");
        render.execute(() -> {
            String message;
            try {
                int rc=PojavGraphics.nativeProbeFrame(id,reverse);
                message=rc==PojavGraphics.PROBE_OK
                        ? "窗口像素回读及交换成功，请目视确认"+(reverse?"左橙右蓝":"左蓝右橙")+"。这不是游戏帧。"
                        : "窗口自检未通过："+failure(rc)+"（"+rc+"）。";
            } catch (LinkageError e) { message="图形 JNI 入口不可用："+e.getClass().getSimpleName(); }
            final String text=message;
            runOnUiThread(() -> {
                if (!closed && token==id && revision==request) { status.setText(text); swap.setEnabled(true); }
            });
        });
    }

    private static String failure(int rc) {
        switch (rc) {
            case PojavGraphics.STALE: return "窗口已失效";
            case PojavGraphics.BUSY: return "窗口或线程已有渲染者";
            case PojavGraphics.EGL_FAILED: return "EGL 初始化或上下文失败";
            case PojavGraphics.NOT_WINDOW: return "无可绘制的真实窗口";
            case PojavGraphics.GL_FAILED: return "GLES 绘制或回读失败";
            case PojavGraphics.PIXEL_MISMATCH: return "回读颜色不符";
            case PojavGraphics.SWAP_FAILED: return "窗口缓冲交换失败";
            default: return "未知错误";
        }
    }

    private void release() {
        long old=token; token=0; revision++;
        // 同步等待已开始的原生绘制结束；过期任务会在 JNI 中按令牌拒绝。
        if (old!=0) PojavGraphics.nativeRelease(old);
    }
    @Override public void surfaceDestroyed(SurfaceHolder holder) {
        release(); swap.setEnabled(false); status.setText("Surface 已释放，没有可用窗口。");
    }
    @Override protected void onDestroy() {
        closed=true; release(); render.shutdownNow(); super.onDestroy();
    }
}
