package io.github.iamsbbushi.pocketagent;

import org.json.JSONArray;
import org.json.JSONObject;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.StringReader;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Convert uiautomator XML into the same compact node schema as AccessibilityService. */
final class UiTree {
    private static final Pattern BOUNDS = Pattern.compile("\\[(-?\\d+),(-?\\d+)\\]\\[(-?\\d+),(-?\\d+)\\]");
    final JSONObject screen;
    final JSONArray nodes;

    private UiTree(JSONObject screen, JSONArray nodes) { this.screen = screen; this.nodes = nodes; }

    static UiTree parse(String xml) throws Exception {
        if (xml.length() > 256 * 1024 || xml.contains("<!DOCTYPE") || xml.contains("<!ENTITY"))
            throw new IllegalArgumentException("无效或过大的 UI XML");
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setExpandEntityReferences(false);
        Document document = factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
        NodeList all = document.getElementsByTagName("node");
        JSONArray nodes = new JSONArray();
        String packageName = "";
        int right = 0, bottom = 0, visited = 0;
        for (int i = 0; i < all.getLength() && visited < 1000 && nodes.length() < 160; i++) {
            visited++;
            Element element = (Element) all.item(i);
            Matcher bounds = BOUNDS.matcher(element.getAttribute("bounds"));
            if (!bounds.matches()) continue;
            int l = Integer.parseInt(bounds.group(1)), t = Integer.parseInt(bounds.group(2));
            int r = Integer.parseInt(bounds.group(3)), b = Integer.parseInt(bounds.group(4));
            right = Math.max(right, r); bottom = Math.max(bottom, b);
            if (packageName.isEmpty()) packageName = element.getAttribute("package");
            String text = element.getAttribute("text"), description = element.getAttribute("content-desc");
            String className = element.getAttribute("class"), viewId = element.getAttribute("resource-id");
            boolean editable = className.endsWith("EditText") || "true".equals(element.getAttribute("editable"));
            boolean clickable = "true".equals(element.getAttribute("clickable"));
            boolean scrollable = "true".equals(element.getAttribute("scrollable"));
            if (r <= l || b <= t || (text.isEmpty() && description.isEmpty() && !editable && !clickable && !scrollable)) continue;
            int depth = 0;
            for (Node parent = element.getParentNode(); parent instanceof Element; parent = parent.getParentNode()) depth++;
            JSONObject item = new JSONObject().put("node", nodes.length()).put("depth", depth)
                    .put("bounds", new JSONArray().put(l).put(t).put(r).put(b));
            if (!text.isEmpty()) item.put("text", text);
            if (!description.isEmpty()) item.put("description", description);
            if (!viewId.isEmpty()) item.put("view_id", viewId);
            if (!className.isEmpty()) item.put("class", className.substring(className.lastIndexOf('.') + 1));
            if (editable) item.put("editable", true);
            if (clickable) item.put("clickable", true);
            if (scrollable) item.put("scrollable", true);
            for (String state : new String[]{"focused", "checked", "selected"})
                if ("true".equals(element.getAttribute(state))) item.put(state, true);
            if ("false".equals(element.getAttribute("enabled"))) item.put("enabled", false);
            nodes.put(item);
        }
        if (nodes.length() == 0) throw new IllegalStateException("当前 UI 没有可读取节点");
        return new UiTree(new JSONObject().put("ok", true).put("backend", "shizuku")
                .put("package", packageName).put("window", new JSONArray().put(0).put(0).put(right).put(bottom))
                .put("nodes", nodes).put("truncated", visited < all.getLength()), nodes);
    }

    JSONObject find(JSONObject args, boolean editableOnly) throws Exception {
        int requested = args.optInt("node", -1);
        String query = args.optString("text_match", "").toLowerCase(Locale.ROOT);
        JSONObject best = null;
        int bestScore = Integer.MAX_VALUE;
        for (int i = 0; i < nodes.length(); i++) {
            JSONObject item = nodes.getJSONObject(i);
            if (!item.optBoolean("enabled", true) || (editableOnly && !item.optBoolean("editable"))) continue;
            if (requested >= 0 && requested == item.optInt("node")) return item;
            if (requested >= 0) continue;
            if (editableOnly && query.isEmpty() && item.optBoolean("focused")) return item;
            if (query.isEmpty()) continue;
            boolean interactive = item.optBoolean("clickable") || item.optBoolean("editable");
            for (String key : new String[]{"text", "description", "view_id"}) {
                String value = item.optString(key).toLowerCase(Locale.ROOT);
                if (value.isEmpty()) continue;
                int score = value.equals(query) ? interactive ? 0 : 1 : value.contains(query) ? interactive ? 2 : 3 : -1;
                if (score >= 0 && score < bestScore) { best = item; bestScore = score; }
            }
        }
        return best;
    }
}
