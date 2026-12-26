package dev.zpcl.nextlab.tests;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Process;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import dev.zpcl.nextlab.EngineActivity;
import dev.zpcl.nextlab.MainActivity;
import dev.zpcl.nextlab.ProbeEvidence;
import dev.zpcl.nextlab.RuntimeProvision;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;

/** Installs only this app's bundled JRE and presses the actual UI. No shell/granted storage access. */
public final class EngineAcceptance extends Instrumentation {
    @Override public void onCreate(Bundle extras) { super.onCreate(extras); start(); }
    private static void expect(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    private static boolean matches(CharSequence value, String label) {
        return value != null && label.contentEquals(value);
    }
    private static boolean findTarget(AccessibilityNodeInfo root, String label, boolean click) {
        ArrayDeque<AccessibilityNodeInfo> nodes = new ArrayDeque<>();
        nodes.add(root);
        while (!nodes.isEmpty()) {
            AccessibilityNodeInfo node = nodes.removeFirst();
            if (!node.isVisibleToUser()) continue;
            if (matches(node.getText(), label) || matches(node.getContentDescription(), label)) {
                if (!click) return true;
                for (AccessibilityNodeInfo cursor = node; cursor != null; cursor = cursor.getParent()) {
                    if (cursor.isEnabled() && cursor.isClickable() && cursor.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        return true;
                    }
                }
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) nodes.addLast(child);
            }
        }
        return false;
    }
    private void awaitTarget(String label, boolean click) {
        long deadline = SystemClock.elapsedRealtime() + 5000;
        do {
            AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
            if (root != null && matches(root.getPackageName(), getTargetContext().getPackageName()) && findTarget(root, label, click)) return;
            SystemClock.sleep(100);
        } while (SystemClock.elapsedRealtime() < deadline);
        throw new AssertionError((click ? "Missing or disabled UI action: " : "Missing visible page content: ") + label);
    }
    private void press(String label) { awaitTarget(label, true); }
    private void visible(String label) { awaitTarget(label, false); }
    private static String small(File file) throws Exception {
        if (!file.isFile() || file.length()>2048) return "";
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }
    @Override public void onStart() {
        Bundle out = new Bundle(); int result = Activity.RESULT_CANCELED;
        Activity home = null, engine = null; ActivityMonitor monitor = null;
        try {
            Context target = getTargetContext();
            RuntimeProvision.install(target);
            expect(RuntimeProvision.isReady(target), "Installed runtime is not ready");
            // 首启解压弹层另行验收；这里只走主界面与 Java 自检。
            dev.zpcl.nextlab.JavaRuntimes.INSTANCE.markFirstExtractDone(target);
            home=startActivitySync(new Intent(target,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            waitForIdleSync();
            press("主导航：下载"); visible("最新版本");
            press("Mod"); visible("搜索Mod");
            press("主导航：联机"); visible("联机状态");
            press("主导航：设置"); visible("启动选项");
            press("主导航：更多"); visible("搜索帮助");
            press("关于与鸣谢"); visible("关于");
            press("主导航：启动");
            press("版本选择"); visible("搜索版本");
            press("返回"); waitForIdleSync();
            visible("启动内置引擎");
            android.content.SharedPreferences journal=target.getSharedPreferences("engine_screen",Context.MODE_PRIVATE);
            String old=journal.getString("run", "");
            monitor=addMonitor(EngineActivity.class.getName(), null, false);
            press("启动内置引擎"); engine=monitor.waitForActivityWithTimeout(8000);
            expect(engine!=null && engine.getPackageName().equals(target.getPackageName()), "Home did not open the embedded engine");
            waitForIdleSync();
            press("预览镐子动画"); visible("镐子动画预览"); visible("仅预览，不运行自检");
            SystemClock.sleep(2500);
            visible("镐子动画预览"); press("关闭预览"); visible("运行 Java 自检");
            expect(old.equals(journal.getString("run", "")), "Opening the engine or preview must not start a probe");
            press("运行 Java 自检"); waitForIdleSync();
            String id=journal.getString("run", "");
            expect(id!=null && id.matches("[0-9a-f]{32}") && !id.equals(old), "No fresh probe session");
            File dir=new File(new File(target.getNoBackupFilesDir(),"engine-runs"),id);
            File exitFile = new File(dir,"exit");
            long deadline=SystemClock.elapsedRealtime()+125000;
            while (!exitFile.isFile() && SystemClock.elapsedRealtime()<deadline) SystemClock.sleep(200);
            String exit=small(exitFile).trim();
            String receipt=ProbeEvidence.validResult(id, small(new File(dir,"java-result")));
            expect(receipt!=null && exit.equals("0"),
                    "Missing guest receipt or non-zero/missing JLI exit; state=" + small(new File(dir,"state")) + "; exit=" + exit);
            int gamePid=Integer.parseInt(small(new File(dir,"pid")));
            expect(gamePid>0 && gamePid!=Process.myPid(),"Guest did not run in a separate process");
            out.putString("guest",receipt); out.putString("runId",id);
            out.putString("result","PASS: home -> private game process -> Java receipt and normal JLI exit (not Minecraft)"); result=Activity.RESULT_OK;
        } catch (Throwable t) { out.putString("result","FAIL: "+t.getClass().getSimpleName()+": "+t.getMessage()); }
        finally {
            if (monitor!=null) removeMonitor(monitor);
            for (Activity screen: new Activity[]{engine,home}) if (screen!=null) runOnMainSync(screen::finish);
            finish(result,out);
        }
    }
}
