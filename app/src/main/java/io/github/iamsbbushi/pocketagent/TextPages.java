package io.github.iamsbbushi.pocketagent;
import java.util.List;
/** Bounded display only. History and model context retain the complete text. */
final class TextPages {
    static final int LIMIT=8000;
    final String text;final int page,pages;
    private TextPages(String text,int page,int pages){this.text=text;this.page=page;this.pages=pages;}
    static TextPages of(List<String> pieces,int requested){
        long length=0;for(String part:pieces)length+=part.length();length+=Math.max(0,pieces.size()-1)*2L;
        int pages=(int)Math.max(1,(length+LIMIT-1)/LIMIT),page=Math.max(0,Math.min(requested,pages-1));
        long start=(long)page*LIMIT,end=Math.min(length,start+LIMIT),offset=0;
        if(start>0&&start<length&&Character.isLowSurrogate(charAt(pieces,start))&&Character.isHighSurrogate(charAt(pieces,start-1)))start--;
        if(end>0&&end<length&&Character.isHighSurrogate(charAt(pieces,end-1))&&Character.isLowSurrogate(charAt(pieces,end)))end--;
        StringBuilder result=new StringBuilder(LIMIT+2);
        for(int i=0;i<pieces.size()&&offset<end;i++){
            String part=pieces.get(i);long next=offset+part.length();
            if(next>start&&offset<end)result.append(part,(int)Math.max(0,start-offset),(int)Math.min(part.length(),end-offset));
            offset=next;
            if(i+1<pieces.size()){
                if(offset+2>start&&offset<end)result.append("\n\n",(int)Math.max(0,start-offset),(int)Math.min(2,end-offset));
                offset+=2;
            }
        }
        return new TextPages(result.toString(),page,pages);
    }
    private static char charAt(List<String> pieces,long index){
        for(int i=0;i<pieces.size();i++){
            String part=pieces.get(i);if(index<part.length())return part.charAt((int)index);index-=part.length();
            if(i+1<pieces.size()){if(index<2)return '\n';index-=2;}
        }
        throw new IndexOutOfBoundsException();
    }
}
