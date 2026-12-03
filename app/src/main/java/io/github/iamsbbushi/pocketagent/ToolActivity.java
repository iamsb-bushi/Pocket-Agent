package io.github.iamsbbushi.pocketagent;

import org.json.JSONObject;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;

/** Stable call IDs, not guessed from human-readable tool log strings. */
final class ToolActivity {
    String id, name, status;
    long started, ended;
    boolean active(){return "pending".equals(status)||"running".equals(status);}
    String label(){return switch(status){case "pending" -> "等待执行";case "running" -> "运行中";
        case "completed" -> "已完成";case "error" -> "失败";case "interrupted" -> "已中断";default -> status;};}
    JSONObject toJson() throws Exception {return new JSONObject().put("id",id).put("name",name).put("status",status).put("started",started).put("ended",ended);}
    static ToolActivity from(JSONObject v){ToolActivity t=new ToolActivity();t.id=v.optString("id");t.name=v.optString("name");t.status=v.optString("status");t.started=v.optLong("started");t.ended=v.optLong("ended");return t;}
    static boolean update(LinkedHashMap<String,ToolActivity> calls,JSONObject part,long now){
        JSONObject state=part.optJSONObject("state");String id=part.optString("callID",part.optString("id"));
        if(id.isEmpty()||state==null)return false;
        String status=state.optString("status");
        if(!List.of("pending","running","completed","error").contains(status))return false;
        ToolActivity t=calls.get(id);
        if(t==null){t=new ToolActivity();t.id=id;t.name=part.optString("tool","tool");t.started=now;calls.put(id,t);}
        else if(!t.active()&&!"interrupted".equals(t.status))return false; // Late duplicate cannot resurrect a terminal call.
        if(status.equals(t.status))return false;
        t.status=status;if(!t.active())t.ended=now;return true;
    }
    static List<ToolActivity> visible(LinkedHashMap<String,ToolActivity> calls){
        List<ToolActivity> all=new ArrayList<>(calls.values()),out=new ArrayList<>();
        // Bounded cards; all lifecycle text remains available in the existing log.
        for(ToolActivity t:all)if(t.active()&&out.size()<8)out.add(t);
        int start=Math.max(0,all.size()-(8-out.size()));
        for(int i=start;i<all.size()&&out.size()<8;i++)if(!all.get(i).active())out.add(all.get(i));
        return out;
    }
}
