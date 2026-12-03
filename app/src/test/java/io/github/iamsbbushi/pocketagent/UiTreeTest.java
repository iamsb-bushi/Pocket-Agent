package io.github.iamsbbushi.pocketagent;

import org.junit.Test;
import org.json.JSONObject;
import static org.junit.Assert.*;

public class UiTreeTest {
    private static final String XML = """
        <?xml version="1.0" encoding="UTF-8"?>
        <hierarchy><node text="" class="android.widget.FrameLayout" package="com.miui.calculator" bounds="[0,0][1080,2400]">
          <node text="计算" class="android.widget.TextView" bounds="[0,10][100,60]"/>
          <node text="1" resource-id="com.miui.calculator:id/digit_1" class="android.widget.Button" clickable="true" enabled="true" bounds="[10,100][100,200]"/>
          <node text="" resource-id="com.miui.calculator:id/btn_equal" content-desc="等于" class="android.widget.Button" clickable="true" bounds="[100,100][200,200]"/>
          <node text="初始" class="android.widget.EditText" focused="true" bounds="[0,200][400,300]"/>
          <node text="1" class="android.widget.TextView" bounds="[0,0][0,0]"/>
        </node></hierarchy>
        """;

    @Test public void unicodeAndWindowArePreserved() throws Exception {
        UiTree tree = UiTree.parse(XML);
        assertEquals("com.miui.calculator", tree.screen.getString("package"));
        assertEquals("计算", tree.nodes.getJSONObject(0).getString("text"));
        assertEquals(4, tree.nodes.length());
        assertEquals(2400, tree.screen.getJSONArray("window").getInt(3));
        assertFalse(tree.screen.getBoolean("truncated"));
    }

    @Test public void semanticIdAndDescriptionSelectClickableNodes() throws Exception {
        UiTree tree = UiTree.parse(XML);
        assertEquals("1", tree.find(new JSONObject().put("text_match", "digit_1"), false).getString("text"));
        assertEquals("等于", tree.find(new JSONObject().put("text_match", "等于"), false).getString("description"));
        assertEquals(1, tree.find(new JSONObject().put("node", 1), false).getInt("node"));
        assertNull(tree.find(new JSONObject().put("text_match", "missing"), false));
    }

    @Test public void focusedEditableSelection() throws Exception {
        assertEquals("初始", UiTree.parse(XML).find(new JSONObject(), true).getString("text"));
        assertNull(UiTree.parse(XML).find(new JSONObject().put("node", 1), true));
    }

    @Test(expected = IllegalArgumentException.class) public void externalEntitiesAreRejected() throws Exception {
        UiTree.parse("<!DOCTYPE root [<!ENTITY leak SYSTEM 'file:///private'>]><hierarchy/>");
    }

    @Test public void shellQuotingDoesNotInterpolate() {
        assertEquals("'a'\\''b'", PhoneController.quote("a'b"));
        assertEquals("'$(id); *'", PhoneController.quote("$(id); *"));
    }
}
