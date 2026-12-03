package io.github.iamsbbushi.pocketagent;

import android.graphics.Bitmap;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.lang.reflect.*;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.Assert.*;

/** Synthetic native snapshots only. Does not send a prompt or persist user history. */
@RunWith(AndroidJUnit4.class)
public class StreamUiDeviceTest {
    private Field field(Class<?> type,String name)throws Exception{Field f=type.getDeclaredField(name);f.setAccessible(true);return f;}
    private JSONObject tool(String status)throws Exception{return new JSONObject().put("id","part-test").put("callID","call-test").put("tool","read").put("state",new JSONObject().put("status",status));}
    @Test public void realLifecycleShapeRendersOneCardAndStreamingFinishesAsMarkdown()throws Exception{
        assertFalse(PhoneAgentService.isRunning());
        AtomicReference<Object> original=new AtomicReference<>();
        ChatStore.Conversation fixture=new ChatStore.Conversation();fixture.id="stream-ui-test";fixture.title="流式与工具状态验收";fixture.modelId=DeepSeekProvider.FLASH;
        ChatStore.Entry reply=fixture.add("assistant","**流式测试**");reply.reasoning="只展示模型实际返回的思考文本";
        reply.runtimeStatus="正在发送模型请求 · 等待服务器响应";
        try(ActivityScenario<MainActivity> scenario=ActivityReady.launch()){
            try {
                scenario.onActivity(a->{try{
                    Field chat=field(MainActivity.class,"conversation");original.set(chat.get(a));chat.set(a,fixture);
                    Method render=MainActivity.class.getDeclaredMethod("renderConversation",boolean.class);render.setAccessible(true);render.invoke(a,true);
                    Object row=((Map<?,?>)field(MainActivity.class,"rows").get(a)).get(reply.id);
                    TextView body=(TextView)field(row.getClass(),"body").get(row),state=(TextView)field(row.getClass(),"state").get(row);
                    assertEquals("**流式测试**",body.getText().toString());assertTrue(state.getText().toString().contains("等待服务器"));
                    long start=System.nanoTime();
                    for(int i=0;i<150;i++){reply.content="**流式测试** "+i;render.invoke(a,false);}
                    for(String status:new String[]{"pending","running","completed"}){
                        assertTrue(ToolActivity.update(reply.toolCalls,tool(status),System.currentTimeMillis()));reply.toolRevision++;render.invoke(a,false);
                        LinearLayout cards=(LinearLayout)field(row.getClass(),"toolCards").get(row);assertEquals(1,cards.getChildCount());
                        assertTrue(cards.getChildAt(0).getContentDescription().toString().contains(reply.toolCalls.get("call-test").label()));
                        if(status.equals("running"))assertTrue(state.getText().toString().contains("工具运行中"));
                    }
                    reply.status="complete";render.invoke(a,false);assertEquals("流式测试 149",body.getText().toString());
                    assertEquals(View.GONE,((View)field(row.getClass(),"spinner").get(row)).getVisibility());
                    Bundle report=new Bundle();report.putString("stream","STREAM_UI synthetic_snapshots=150 elapsed_ms="+(System.nanoTime()-start)/1000000+" final_markdown=true tool_cards=1\n");
                    InstrumentationRegistry.getInstrumentation().sendStatus(2,report);
                }catch(Exception e){throw new AssertionError(e);}});
                InstrumentationRegistry.getInstrumentation().waitForIdleSync();
                Bitmap screenshot=InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
                if(screenshot!=null){try(java.io.FileOutputStream out=new java.io.FileOutputStream(new java.io.File(InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir(),"stream-ui-fixture.png"))){screenshot.compress(Bitmap.CompressFormat.PNG,100,out);}finally{screenshot.recycle();}}
            } finally {
                scenario.onActivity(a->{try{field(MainActivity.class,"conversation").set(a,original.get());Method render=MainActivity.class.getDeclaredMethod("renderConversation",boolean.class);render.setAccessible(true);render.invoke(a,true);}catch(Exception e){throw new AssertionError(e);}});
            }
        }
    }
}
