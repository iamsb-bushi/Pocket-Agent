package io.github.iamsbbushi.pocketagent;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.Locale;
import java.util.UUID;

/** A11y semantic controls plus explicitly selected Shizuku or root shell backends. */
final class PhoneController implements AutoCloseable {
    private final Context context;
    private final Prefs prefs;
    private final String backend;
    private final ShizukuShell shell;
    private final RootShell rootShell = new RootShell();
    private volatile boolean closed;
    private UiTree lastTree;
    private long lastScreenAt;

    PhoneController(Context context) {
        this.context = context.getApplicationContext();
        prefs = new Prefs(this.context);
        backend = prefs.phoneBackend();
        shell = ShizukuShell.get(this.context);
    }

    static boolean isReady(Context context) {
        String backend = new Prefs(context).phoneBackend();
        if ("accessibility".equals(backend)) return PhoneUseAccessibilityService.isReady();
        if ("shizuku".equals(backend)) return ShizukuShell.authorized();
        if ("root".equals(backend)) return RootShell.isReady();
        return PhoneUseAccessibilityService.isReady() || ShizukuShell.authorized();
    }

    static String backendLabel(Context context) {
        String backend = new Prefs(context).phoneBackend();
        if ("accessibility".equals(backend)) return "无障碍";
        if ("shizuku".equals(backend)) return "Shizuku / ADB";
        if ("root".equals(backend)) return RootShell.isReady() ? "Root / UID 0" : "Root 待授权测试";
        return PhoneUseAccessibilityService.isReady() ? "无障碍 + 可用 Shizuku" : ShizukuShell.authorized() ? "Shizuku / ADB" : "待授权";
    }

    JSONObject execute(String action, JSONObject args) throws Exception {
        if (closed) throw new IllegalStateException("手机任务已停止");
        if ("capabilities".equals(action)) return capabilities();
        if ("shell".equals(action)) {
            if (!prefs.shellEnabled()) throw new IllegalStateException("设置中已关闭 Agent shell 命令");
            JSONObject result = deviceShell(args.getString("command"), args.optInt("timeout_ms", 15_000),
                    args.optInt("output_bytes", 16_384));
            synchronized (this) { lastTree = null; }
            return result;
        }
        if (!"shizuku".equals(backend) && !"root".equals(backend) && PhoneUseAccessibilityService.isReady())
            return PhoneUseAccessibilityService.execute(action, args).put("backend", "accessibility");
        if ("accessibility".equals(backend)) throw new IllegalStateException("请启用 Phone Use 无障碍服务");
        if ("root".equals(backend)) {
            if (!RootShell.isReady()) throw new IllegalStateException("Root 尚未授权测试");
            return executeShellControls(action, args);
        }
        if (!ShizukuShell.authorized()) throw new IllegalStateException(ShizukuShell.status());
        return executeShellControls(action, args);
    }

    private JSONObject capabilities() throws Exception {
        return new JSONObject().put("ok", true).put("backend", backendLabel(context))
                .put("accessibility", PhoneUseAccessibilityService.isReady())
                .put("shizuku_authorized", ShizukuShell.authorized())
                .put("shizuku_execution_connected", ShizukuShell.executionConnected())
                .put("root_selected", "root".equals(backend))
                .put("root_verified", RootShell.isReady())
                .put("agent_shell", prefs.shellEnabled() && ("root".equals(backend) ? RootShell.isReady() : ShizukuShell.authorized()))
                .put("screenshot",(android.os.Build.VERSION.SDK_INT>=30&&PhoneUseAccessibilityService.isReady())||ShizukuShell.authorized()||RootShell.isReady())
                .put("ocr_enabled",prefs.ocrEnabled()).put("ocr_model",prefs.ocrModelId())
                .put("shizuku_status", ShizukuShell.status());
    }

    android.graphics.Bitmap captureScreenshot() throws Exception {
        if(closed)throw new IllegalStateException("手机任务已停止");
        if(!"shizuku".equals(backend)&&!"root".equals(backend)&&PhoneUseAccessibilityService.isReady()&&android.os.Build.VERSION.SDK_INT>=30)return PhoneUseAccessibilityService.captureScreenshot();
        if("accessibility".equals(backend))throw new IllegalStateException("无障碍截图不可用");
        if("root".equals(backend) ? !RootShell.isReady() : !ShizukuShell.authorized())throw new IllegalStateException("截图需要已授权 Root、Shizuku 或 Android30+ 无障碍");
        String path="/data/local/tmp/opencode-ocr-"+UUID.randomUUID()+".png";
        try{JSONObject size=deviceShell("screencap -p "+quote(path)+" && stat -c %s "+quote(path),15000,4096);requireSuccess(size);
            int length=Integer.parseInt(size.getString("output").trim());if(length<=0||length>8*1024*1024)throw new IllegalStateException("截图大小无效或超过 8 MB");
            java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();
            for(int skip=0;bytes.size()<length;skip++){if(closed)throw new InterruptedException("截图已停止");
                JSONObject block=deviceShell("dd if="+quote(path)+" bs=65536 skip="+skip+" count=1 2>/dev/null | base64",5000,100000);requireSuccess(block);
                if(block.optBoolean("truncated"))throw new IllegalStateException("截图传输被截断");byte[] data=android.util.Base64.decode(block.getString("output"),android.util.Base64.DEFAULT);
                if(data.length==0||bytes.size()+data.length>length)throw new IllegalStateException("截图读取长度不一致");bytes.write(data);
            }
            byte[] png=bytes.toByteArray();android.graphics.BitmapFactory.Options options=new android.graphics.BitmapFactory.Options();options.inJustDecodeBounds=true;
            android.graphics.BitmapFactory.decodeByteArray(png,0,png.length,options);if(options.outWidth<=0||options.outHeight<=0||options.outWidth>16000||options.outHeight>16000)throw new IllegalStateException("截图尺寸无效或过大");
            options.inJustDecodeBounds=false;options.inSampleSize=1;while(Math.max(options.outWidth,options.outHeight)/options.inSampleSize>2400)options.inSampleSize*=2;
            android.graphics.Bitmap bitmap=android.graphics.BitmapFactory.decodeByteArray(png,0,png.length,options);
            if(bitmap==null)throw new IllegalStateException("截图无法解码");return bitmap;
        }finally{try{deviceShell("rm -f "+quote(path),3000,512);}catch(Exception ignored){}}
    }

    private synchronized JSONObject executeShellControls(String action, JSONObject args) throws Exception {
        switch (action) {
            case "screen": return screen().screen;
            case "click": {
                JSONObject node = snapshot().find(args, false);
                if (node == null) throw new IllegalArgumentException("找不到要点击的节点；先读取屏幕");
                JSONArray bounds = node.getJSONArray("bounds");
                return command("input tap " + (bounds.getInt(0) + bounds.getInt(2)) / 2 + " "
                        + (bounds.getInt(1) + bounds.getInt(3)) / 2).put("clicked", true).put("node", node.optInt("node"));
            }
            case "tap": return command("input tap " + coordinate(args, "x") + " " + coordinate(args, "y"));
            case "swipe": return command("input swipe " + coordinate(args, "start_x") + " " + coordinate(args, "start_y")
                    + " " + coordinate(args, "end_x") + " " + coordinate(args, "end_y") + " "
                    + Math.max(120, Math.min(3000, args.optInt("duration_ms", 450))));
            case "set_text": {
                String value = args.getString("text");
                if (!value.matches("[\\x20-\\x7e]*") || value.contains("%s"))
                    throw new IllegalArgumentException("ADB input text 只支持基础 ASCII；Unicode 输入请启用无障碍后端");
                JSONObject node = snapshot().find(args, true);
                if (node == null) throw new IllegalArgumentException("找不到可编辑输入框");
                JSONArray b = node.getJSONArray("bounds");
                return command("input tap " + (b.getInt(0) + b.getInt(2)) / 2 + " " + (b.getInt(1) + b.getInt(3)) / 2
                        + " && input keycombination 113 29 && input text " + quote(value.replace(" ", "%s")))
                        .put("set", true).put("length", value.length());
            }
            case "open_app": {
                String packageName = findPackage(args.optString("package_or_name", ""));
                Intent launch = context.getPackageManager().getLaunchIntentForPackage(packageName);
                if (launch == null || launch.getComponent() == null)
                    throw new IllegalArgumentException("找不到应用启动 Activity：" + packageName);
                // Monkey releases the system rotation lock on exit, even for a single
                // launcher event. Start the resolved launcher directly, without touching rotation.
                return command("am start --user current -a android.intent.action.MAIN -c android.intent.category.LAUNCHER"
                        + " -f 0x10200000 -n " + quote(launch.getComponent().flattenToString()))
                        .put("package", packageName).put("launched", true);
            }
            case "back": return command("input keyevent 4");
            case "home": return command("input keyevent 3");
            case "recents": return command("input keyevent 187");
            case "notifications": return command("cmd statusbar expand-notifications");
            case "quick_settings": return command("cmd statusbar expand-settings");
            default: throw new IllegalArgumentException("未知 Phone Use 动作：" + action);
        }
    }

    private UiTree screen() throws Exception {
        String path = "/data/local/tmp/opencode-phone-" + UUID.randomUUID() + ".xml";
        String script = "uiautomator dump --compressed " + quote(path) + " >/dev/null 2>&1; result=$?; "
                + "if [ $result -eq 0 ]; then cat " + quote(path) + "; fi; rm -f " + quote(path) + "; exit $result";
        JSONObject result = deviceShell(script, 20_000, 256 * 1024);
        requireSuccess(result);
        String xml = result.getString("output");
        int start = xml.indexOf("<?xml");
        if (start < 0) start = xml.indexOf("<hierarchy");
        if (start < 0) throw new IllegalStateException("uiautomator 未返回 UI XML");
        lastTree = UiTree.parse(xml.substring(start));
        if ("root".equals(backend)) lastTree.screen.put("backend", "root");
        lastScreenAt = System.currentTimeMillis();
        return lastTree;
    }

    private UiTree snapshot() throws Exception {
        return lastTree == null || System.currentTimeMillis() - lastScreenAt > 30_000 ? screen() : lastTree;
    }

    private JSONObject command(String command) throws Exception {
        if (closed) throw new IllegalStateException("手机任务已停止");
        JSONObject result = deviceShell(command, 12_000, 8192);
        lastTree = null;
        requireSuccess(result);
        return result;
    }

    private static void requireSuccess(JSONObject result) {
        if (!result.optBoolean("ok")) throw new IllegalStateException("手机命令未完成：exit=" + result.optInt("exit_code", -1)
                + (result.optBoolean("timed_out") ? "，超时" : "") + " " + result.optString("output"));
    }

    private String findPackage(String requested) {
        requested = requested.trim();
        if (requested.isEmpty()) throw new IllegalArgumentException("应用名称不能为空");
        PackageManager pm = context.getPackageManager();
        if (requested.matches("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+") && pm.getLaunchIntentForPackage(requested) != null) return requested;
        String normalized = requested.toLowerCase(Locale.ROOT);
        if (normalized.contains("calculator") || requested.contains("计算器")) {
            for (String candidate : new String[]{"com.miui.calculator", "com.android.calculator2", "com.google.android.calculator"})
                if (pm.getLaunchIntentForPackage(candidate) != null) return candidate;
        }
        Intent query = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo app : pm.queryIntentActivities(query, 0)) {
            String label = String.valueOf(app.loadLabel(pm));
            if (label.equalsIgnoreCase(requested) || label.toLowerCase(Locale.ROOT).contains(normalized)) return app.activityInfo.packageName;
        }
        throw new IllegalArgumentException("找不到可启动应用：" + requested);
    }

    static String quote(String value) { return "'" + value.replace("'", "'\\''") + "'"; }
    private static int coordinate(JSONObject args, String key) throws Exception {
        int value = args.getInt(key);
        if (value < 0 || value > 20_000) throw new IllegalArgumentException("坐标无效：" + key);
        return value;
    }

    private JSONObject deviceShell(String command, int timeout, int limit) throws Exception {
        return "root".equals(backend) ? rootShell.execute(command, timeout, limit)
                : shell.execute(command, timeout, limit);
    }

    @Override public void close() { closed = true; rootShell.cancelAll(); shell.cancelAll(); }
}
