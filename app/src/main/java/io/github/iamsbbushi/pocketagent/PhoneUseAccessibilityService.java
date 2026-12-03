package io.github.iamsbbushi.pocketagent;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Bundle;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public final class PhoneUseAccessibilityService extends AccessibilityService {
    private static final int MAX_VISITED_NODES = 800;
    private static final int MAX_OUTPUT_NODES = 120;
    private static volatile PhoneUseAccessibilityService active;

    @Override
    protected void onServiceConnected() {
        active = this;
        super.onServiceConnected();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {}

    @Override
    public void onInterrupt() {}

    @Override
    public void onDestroy() {
        if (active == this) active = null;
        super.onDestroy();
    }

    public static boolean isReady() {
        return active != null;
    }
    static PhoneUseAccessibilityService current(){return active;}

    static android.graphics.Bitmap captureScreenshot() throws Exception {
        PhoneUseAccessibilityService service=active;
        if(service==null)throw new IllegalStateException("无障碍服务尚未启用");
        if(android.os.Build.VERSION.SDK_INT<30)throw new IllegalStateException("此系统的无障碍截图不可用；请使用 Shizuku 截图");
        CountDownLatch done=new CountDownLatch(1);android.graphics.Bitmap[] result=new android.graphics.Bitmap[1];String[] error=new String[1];
        Object lock=new Object();boolean[] abandoned={false};
        service.takeScreenshot(android.view.Display.DEFAULT_DISPLAY,service.getMainExecutor(),new TakeScreenshotCallback(){
            @Override public void onSuccess(ScreenshotResult screenshot){try(android.hardware.HardwareBuffer buffer=screenshot.getHardwareBuffer()){
                android.graphics.Bitmap hardware=android.graphics.Bitmap.wrapHardwareBuffer(buffer,screenshot.getColorSpace());
                if(hardware!=null){android.graphics.Bitmap copy;try{copy=hardware.copy(android.graphics.Bitmap.Config.ARGB_8888,false);}finally{hardware.recycle();}
                    synchronized(lock){if(abandoned[0]){if(copy!=null)copy.recycle();}else result[0]=copy;}}
            }catch(Exception e){error[0]=e.getMessage();}finally{done.countDown();}}
            @Override public void onFailure(int code){error[0]="无障碍截图失败，系统错误="+code;done.countDown();}
        });
        try{if(!done.await(10,TimeUnit.SECONDS)){synchronized(lock){abandoned[0]=true;if(result[0]!=null){result[0].recycle();result[0]=null;}}throw new IllegalStateException("无障碍截图超时");}}
        catch(InterruptedException e){synchronized(lock){abandoned[0]=true;if(result[0]!=null){result[0].recycle();result[0]=null;}}Thread.currentThread().interrupt();throw e;}
        if(result[0]==null)throw new IllegalStateException(error[0]==null?"系统没有返回截图":error[0]);return result[0];
    }

    public static JSONObject execute(String action, JSONObject args) throws Exception {
        PhoneUseAccessibilityService service = active;
        for (int attempt = 0; service == null && attempt < 10; attempt++) {
            Thread.sleep(200);
            service = active;
        }
        if (service == null) throw new IllegalStateException("Phone Use 无障碍服务尚未启用");
        switch (action) {
            case "screen": return service.screen();
            case "click": return service.click(args);
            case "set_text": return service.setText(args);
            case "tap": return service.tap(args);
            case "swipe": return service.swipe(args);
            case "open_app": return service.openApp(args);
            case "back": return service.global(GLOBAL_ACTION_BACK, "back");
            case "home": return service.global(GLOBAL_ACTION_HOME, "home");
            case "recents": return service.global(GLOBAL_ACTION_RECENTS, "recents");
            case "notifications": return service.global(GLOBAL_ACTION_NOTIFICATIONS, "notifications");
            case "quick_settings": return service.global(GLOBAL_ACTION_QUICK_SETTINGS, "quick_settings");
            default: throw new IllegalArgumentException("未知 Phone Use 动作：" + action);
        }
    }

    private synchronized JSONObject screen() throws Exception {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) throw new IllegalStateException("当前窗口不可读取");
        try {
            JSONArray nodes = new JSONArray();
            Deque<NodeDepth> queue = new ArrayDeque<>();
            queue.add(new NodeDepth(root, 0));
            int visited = 0;
            int usefulId = 0;
            while (!queue.isEmpty() && visited < MAX_VISITED_NODES && nodes.length() < MAX_OUTPUT_NODES) {
                NodeDepth item = queue.removeFirst();
                AccessibilityNodeInfo node = item.node;
                visited++;
                if (isUseful(node)) nodes.put(describe(node, usefulId++, item.depth));
                for (int index = 0; index < node.getChildCount(); index++) {
                    AccessibilityNodeInfo child = node.getChild(index);
                    if (child != null) queue.addLast(new NodeDepth(child, item.depth + 1));
                }
                if (node != root) node.recycle();
            }
            boolean truncated = !queue.isEmpty();
            while (!queue.isEmpty()) queue.removeFirst().node.recycle();
            Rect bounds = new Rect();
            root.getBoundsInScreen(bounds);
            return ok()
                    .put("package", chars(root.getPackageName()))
                    .put("window", rect(bounds))
                    .put("nodes", nodes)
                    .put("truncated", truncated);
        } finally {
            root.recycle();
        }
    }

    private synchronized JSONObject click(JSONObject args) throws Exception {
        AccessibilityNodeInfo node = findNode(args);
        if (node == null) throw new IllegalArgumentException("找不到要点击的节点");
        try {
            AccessibilityNodeInfo target = node;
            while (target != null && !target.isClickable()) {
                AccessibilityNodeInfo parent = target.getParent();
                if (target != node) target.recycle();
                target = parent;
            }
            if (target != null && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                if (target != node) target.recycle();
                return ok().put("clicked", true);
            }
            Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            return gesture(bounds.centerX(), bounds.centerY(), bounds.centerX(), bounds.centerY(), 80)
                    .put("fallback", "tap-center");
        } finally {
            node.recycle();
        }
    }

    private synchronized JSONObject setText(JSONObject args) throws Exception {
        String value = args.optString("text", "");
        AccessibilityNodeInfo node = findNode(args);
        if (node == null) {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null) {
                node = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                root.recycle();
            }
        }
        if (node == null) throw new IllegalArgumentException("找不到输入框；先点击输入框或提供 node");
        try {
            Bundle bundle = new Bundle();
            bundle.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value);
            boolean changed = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, bundle);
            if (!changed) throw new IllegalStateException("该节点不支持设置文本");
            return ok().put("set", true).put("length", value.length());
        } finally {
            node.recycle();
        }
    }

    private JSONObject tap(JSONObject args) throws Exception {
        int x = requiredInt(args, "x");
        int y = requiredInt(args, "y");
        return gesture(x, y, x, y, Math.max(60, args.optInt("duration_ms", 80)));
    }

    private JSONObject swipe(JSONObject args) throws Exception {
        return gesture(requiredInt(args, "start_x"), requiredInt(args, "start_y"),
                requiredInt(args, "end_x"), requiredInt(args, "end_y"),
                Math.max(120, Math.min(3000, args.optInt("duration_ms", 450))));
    }

    private JSONObject gesture(int startX, int startY, int endX, int endY, int duration) throws Exception {
        Path path = new Path();
        path.moveTo(startX, startY);
        if (startX != endX || startY != endY) path.lineTo(endX, endY);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, duration))
                .build();
        CountDownLatch latch = new CountDownLatch(1);
        boolean accepted = dispatchGesture(gesture, new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription gestureDescription) { latch.countDown(); }
            @Override public void onCancelled(GestureDescription gestureDescription) { latch.countDown(); }
        }, null);
        if (!accepted) throw new IllegalStateException("系统拒绝手势");
        latch.await(4, TimeUnit.SECONDS);
        return ok().put("gesture", true);
    }

    private JSONObject openApp(JSONObject args) throws Exception {
        String requested = args.optString("package_or_name", args.optString("app", "")).trim();
        if (requested.isEmpty()) throw new IllegalArgumentException("package_or_name 不能为空");
        PackageManager pm = getPackageManager();
        String packageName = requested;
        Intent launch = launchForPackage(pm, packageName);
        String normalized = requested.toLowerCase(Locale.ROOT);
        if (launch == null && (normalized.contains("calculator") || requested.contains("计算器"))) {
            String[] calculatorPackages = {
                    "com.miui.calculator", "com.android.calculator2", "com.google.android.calculator"
            };
            for (String candidate : calculatorPackages) {
                launch = launchForPackage(pm, candidate);
                if (launch != null) {
                    packageName = candidate;
                    break;
                }
            }
        }
        if (launch == null) {
            Intent launcherQuery = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            for (ResolveInfo info : pm.queryIntentActivities(launcherQuery, PackageManager.MATCH_ALL)) {
                String label = String.valueOf(info.loadLabel(pm));
                String candidatePackage = info.activityInfo.packageName;
                if (label.equalsIgnoreCase(requested)
                        || label.toLowerCase(Locale.ROOT).contains(normalized)
                        || candidatePackage.equalsIgnoreCase(requested)) {
                    packageName = candidatePackage;
                    launch = new Intent(Intent.ACTION_MAIN)
                            .addCategory(Intent.CATEGORY_LAUNCHER)
                            .setClassName(candidatePackage, info.activityInfo.name);
                    break;
                }
            }
        }
        if (launch == null) throw new IllegalArgumentException("找不到可启动应用：" + requested);
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        startActivity(launch);
        return ok().put("opened", packageName);
    }

    private static Intent launchForPackage(PackageManager pm, String packageName) {
        try {
            return pm.getLaunchIntentForPackage(packageName);
        } catch (Exception ignored) {
            return null;
        }
    }

    private JSONObject global(int action, String name) throws Exception {
        if (!performGlobalAction(action)) throw new IllegalStateException("系统拒绝全局动作：" + name);
        return ok().put("global_action", name);
    }

    private AccessibilityNodeInfo findNode(JSONObject args) {
        int requestedId = args.has("node") ? args.optInt("node", -1) : args.optInt("node_id", -1);
        String text = args.optString("text_match", args.optString("label", "")).trim();
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return null;
        Deque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        int visited = 0;
        int usefulId = 0;
        AccessibilityNodeInfo result = null;
        int bestScore = Integer.MAX_VALUE;
        while (!queue.isEmpty() && visited < MAX_VISITED_NODES) {
            AccessibilityNodeInfo node = queue.removeFirst();
            visited++;
            boolean useful = isUseful(node);
            boolean idMatch = requestedId >= 0 && useful && usefulId == requestedId;
            if (useful) usefulId++;
            if (idMatch) {
                result = AccessibilityNodeInfo.obtain(node);
            } else if (requestedId < 0) {
                int score = matchScore(node, text);
                if (score >= 0 && score < bestScore) {
                    if (result != null) result.recycle();
                    result = AccessibilityNodeInfo.obtain(node);
                    bestScore = score;
                }
            }
            for (int index = 0; index < node.getChildCount(); index++) {
                AccessibilityNodeInfo child = node.getChild(index);
                if (child != null) queue.addLast(child);
            }
            node.recycle();
            if (idMatch || bestScore == 0) break;
        }
        while (!queue.isEmpty()) queue.removeFirst().recycle();
        return result;
    }

    private static int matchScore(AccessibilityNodeInfo node, String query) {
        if (query.isEmpty()) return -1;
        String needle = query.toLowerCase(Locale.ROOT);
        String[] values = {
                chars(node.getText()).toLowerCase(Locale.ROOT),
                chars(node.getContentDescription()).toLowerCase(Locale.ROOT),
                chars(node.getViewIdResourceName()).toLowerCase(Locale.ROOT)
        };
        boolean interactive = node.isClickable() || node.isEditable();
        for (String value : values) {
            if (!value.isEmpty() && value.equals(needle)) return interactive ? 0 : 1;
        }
        for (String value : values) {
            if (!value.isEmpty() && value.contains(needle)) return interactive ? 2 : 3;
        }
        return -1;
    }

    private static JSONObject describe(AccessibilityNodeInfo node, int id, int depth) throws Exception {
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        JSONObject result = new JSONObject()
                .put("node", id)
                .put("depth", depth)
                .put("bounds", rect(bounds));
        String text = chars(node.getText());
        String description = chars(node.getContentDescription());
        String viewId = chars(node.getViewIdResourceName());
        String className = chars(node.getClassName());
        int classDot = className.lastIndexOf('.');
        if (!text.isEmpty()) result.put("text", text);
        if (!description.isEmpty()) result.put("description", description);
        if (!viewId.isEmpty()) result.put("view_id", viewId);
        if (!className.isEmpty()) result.put("class", classDot >= 0 ? className.substring(classDot + 1) : className);
        if (node.isClickable()) result.put("clickable", true);
        if (node.isEditable()) result.put("editable", true);
        if (node.isScrollable()) result.put("scrollable", true);
        if (!node.isEnabled()) result.put("enabled", false);
        if (node.isChecked()) result.put("checked", true);
        if (node.isSelected()) result.put("selected", true);
        return result;
    }

    private static boolean isUseful(AccessibilityNodeInfo node) {
        return !chars(node.getText()).isEmpty()
                || !chars(node.getContentDescription()).isEmpty()
                || node.isClickable()
                || node.isEditable()
                || node.isScrollable();
    }

    private static JSONArray rect(Rect rect) {
        return new JSONArray().put(rect.left).put(rect.top).put(rect.right).put(rect.bottom);
    }

    private static String chars(CharSequence value) {
        return value == null ? "" : value.toString();
    }

    private static int requiredInt(JSONObject args, String key) {
        if (!args.has(key)) throw new IllegalArgumentException("缺少参数：" + key);
        return args.optInt(key);
    }

    private static JSONObject ok() throws Exception {
        return new JSONObject().put("ok", true);
    }

    private static final class NodeDepth {
        final AccessibilityNodeInfo node;
        final int depth;
        NodeDepth(AccessibilityNodeInfo node, int depth) {
            this.node = node;
            this.depth = depth;
        }
    }
}
