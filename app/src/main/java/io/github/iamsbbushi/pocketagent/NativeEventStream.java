package io.github.iamsbbushi.pocketagent;

import org.json.JSONObject;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** Reconciles native text deltas with the CLI's completed-part snapshots. */
final class NativeEventStream {
    record Update(boolean handled, String session, String snapshot, JSONObject forwarded) {}
    private final String token;
    private String session = "", last = "";
    private String lastTitle = "";
    private final Map<String,String> roles = new HashMap<>();
    private final Map<String,String> partTypes = new HashMap<>();
    private final LinkedHashMap<String,String> text = new LinkedHashMap<>();
    private final LinkedHashMap<String,String> reasoning = new LinkedHashMap<>();
    private String lastReasoning = "";
    private final Map<String,String> toolStates = new HashMap<>();
    private final java.util.Set<String> completedParts = new java.util.HashSet<>();
    private int legacy;

    NativeEventStream(String token) { this.token = token; }
    Update accept(JSONObject input) throws Exception {
        String type=input.optString("type");
        if ("phone_stream_event".equals(type)) {
            if (!token.equals(input.optString("token"))) return new Update(true,"",null,null);
            String id=input.optString("sessionID");
            if(id.isEmpty() || (!session.isEmpty()&&!session.equals(id)))return new Update(true,"",null,null);
            session=id;JSONObject event=input.getJSONObject("event"), p=event.optJSONObject("properties");
            if(p==null)return new Update(true,id,null,null);
            type=event.optString("type");
            if ("phone.request".equals(type)) return new Update(true,id,null,
                    new JSONObject().put("type","request_phase").put("phase",p.optString("phase")).put("http_status",p.optInt("status")));
            if ("session.status".equals(type)) {
                JSONObject status=p.optJSONObject("status");
                if(status!=null && "retry".equals(status.optString("type")))return new Update(true,id,null,
                        new JSONObject().put("type","request_phase").put("phase","retry").put("attempt",status.optInt("attempt")));
            }
            if ("session.updated".equals(type)) {
                JSONObject info = p.optJSONObject("info");
                String title = info == null || !id.equals(info.optString("id")) ? "" : ConversationTitle.clean(info.optString("title"));
                if (!title.isEmpty() && !title.equals(lastTitle)) {
                    lastTitle = title;
                    return new Update(true, id, null, new JSONObject().put("type", "session_title").put("sessionID", id).put("title", title));
                }
            } else if("message.updated".equals(type)) {
                JSONObject info=p.optJSONObject("info");if(info!=null)roles.put(info.optString("id"),info.optString("role"));
            } else if("message.part.delta".equals(type)) {
                String part=p.optString("partID"), message=p.optString("messageID");
                if(!part.isEmpty() && !completedParts.contains(part) && "text".equals(p.optString("field")) && "assistant".equals(roles.get(message))) {
                    if("text".equals(partTypes.get(part)))text.put(part,text.getOrDefault(part,"")+p.optString("delta"));
                    else if("reasoning".equals(partTypes.get(part))) {
                        reasoning.put(part,reasoning.getOrDefault(part,"")+p.optString("delta"));return reasoningUpdate(id);
                    }
                }
            } else if("message.part.updated".equals(type)) {
                JSONObject part=p.optJSONObject("part");
                if(part!=null)partTypes.put(part.optString("id"),part.optString("type"));
                if(part!=null && "assistant".equals(roles.get(part.optString("messageID")))) {
                    if("text".equals(part.optString("type")))savePart(part,false);
                    if("reasoning".equals(part.optString("type"))) {
                        savePart(part,false,reasoning);return reasoningUpdate(id);
                    }
                    if("tool".equals(part.optString("type"))) {
                        JSONObject state=part.optJSONObject("state");String key=part.optString("id");
                        String status=state==null?"":state.optString("status");
                        // Lifecycle transitions and completed output, not every verbose progress byte.
                        if(!status.equals(toolStates.put(key,status)))return new Update(true,id,null,
                                new JSONObject().put("type","tool_use").put("sessionID",id).put("part",part));
                    }
                }
            } else if("session.error".equals(type))return new Update(true,id,null,
                    new JSONObject().put("type","error").put("error",p.opt("error")));
            return update(id);
        }
        String id=input.optString("sessionID");
        if(!id.isEmpty() && session.isEmpty())session=id;
        if(!id.isEmpty()&&!session.equals(id))return new Update(true,"",null,null);
        if("text".equals(type)) {
            JSONObject part=input.optJSONObject("part");if(part!=null)savePart(part,true);
            return update(id);
        }
        if("reasoning".equals(type)) {
            JSONObject part=input.optJSONObject("part");if(part!=null)savePart(part,true,reasoning);
            return reasoningUpdate(id);
        }
        if(type.startsWith("tool")){
            JSONObject part=input.optJSONObject("part"),state=part==null?null:part.optJSONObject("state");
            if(state!=null){String key=part.optString("id"),status=state.optString("status");
                if(!key.isEmpty()&&status.equals(toolStates.put(key,status)))return new Update(true,id,null,null);}
        }
        return new Update(false,id,null,input);
    }
    private void savePart(JSONObject part,boolean complete) {
        savePart(part,complete,text);
    }
    private void savePart(JSONObject part,boolean complete,LinkedHashMap<String,String> target) {
        String id=part.optString("id");if(id.isEmpty())id="legacy-"+(legacy++);
        String value=part.optString("text"), old=target.get(id);
        JSONObject time=part.optJSONObject("time");boolean ended=complete || time!=null&&time.optLong("end")>0;
        if (ended) completedParts.add(id);
        if(old==null || ended || value.length()>=old.length())target.put(id,value);
    }
    private Update reasoningUpdate(String id) throws Exception {
        StringBuilder all=new StringBuilder();
        for(String value:reasoning.values())if(!value.isEmpty()){if(all.length()>0)all.append("\n\n");all.append(value);}
        String current=all.toString();if(lastReasoning.equals(current))return new Update(true,id,null,null);
        lastReasoning=current;
        return new Update(true,id,null,new JSONObject().put("type","reasoning_snapshot").put("text",current));
    }
    private Update update(String id) {
        StringBuilder all=new StringBuilder();
        for(String value:text.values())if(!value.isEmpty()){if(all.length()>0)all.append("\n\n");all.append(value);}
        String current=all.toString();if(last.equals(current))return new Update(true,id,null,null);
        last=current;return new Update(true,id,current,null);
    }
    static String appended(String previous,String current) throws java.io.IOException {
        if(!current.startsWith(previous))throw new java.io.IOException("原生流式快照与已输出正文不一致");
        return current.substring(previous.length());
    }
}
