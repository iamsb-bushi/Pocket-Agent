package io.github.iamsbbushi.pocketagent;

/** First-turn AI metadata in the SAME native completion, never a second provider route. */
final class ConversationTitleStream {
    record View(String body,String title) {}
    private final String open,close;
    private String emitted="";
    ConversationTitleStream(String nonce){
        if(nonce!=null&&!nonce.matches("[a-zA-Z0-9]{1,64}"))throw new IllegalArgumentException("Invalid title nonce");
        open=nonce==null?null:"\n<opencode_title_"+nonce+">";
        close=nonce==null?null:"</opencode_title_"+nonce+">";
    }
    String instructions(){
        if(open==null)return "";
        return "\nApp metadata contract (separate from the visible answer): after fulfilling the actual user request, "
                +"append exactly one final metadata line with a concise AI-generated title in the user's language. "
                +"This metadata is removed before displaying the answer, so an 'only reply' request still shows only its requested answer. "
                +"Do not call tools for naming, do not change the task or describe this contract. "
                +"Use 6-18 Chinese characters or 3-8 words that describe the current user request, not policy, mode or local memory. "
                +"Format:"+open+"TITLE"+close+"\n";
    }
    View update(String raw,boolean complete){
        if(open==null)return new View(raw,"");
        int index=raw.indexOf(open);
        if(index<0){
            // Hold only a possible ASCII marker prefix; never flash metadata as body.
            if(!complete)for(int length=Math.min(raw.length(),open.length()-1);length>0;length--)
                if(raw.endsWith(open.substring(0,length)))return new View(raw.substring(0,raw.length()-length),"");
            return new View(raw,"");
        }
        String body=raw.substring(0,index).stripTrailing(),title="";
        int end=raw.indexOf(close,index+open.length());
        if(end>=0){
            String proposed=ConversationTitle.clean(raw.substring(index+open.length(),end));
            if(!proposed.isEmpty()&&!proposed.equals(emitted)){emitted=proposed;title=proposed;}
        }
        return new View(body,title);
    }
}
