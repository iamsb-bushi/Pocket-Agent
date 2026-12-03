package io.github.iamsbbushi.pocketagent;
import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;
public final class TextPagesTest {
    @Test public void shortAndEmptyTextKeepExactContent(){
        assertEquals("",TextPages.of(Collections.emptyList(),0).text);
        assertEquals("hello",TextPages.of(List.of("hello"),0).text);assertEquals(1,TextPages.of(List.of("hello"),0).pages);
    }
    @Test public void longBodyIsFullyAccessibleAcrossBoundedPages(){
        String source="code\n".repeat(20000);TextPages first=TextPages.of(List.of(source),0);StringBuilder restored=new StringBuilder();
        for(int i=0;i<first.pages;i++){String page=TextPages.of(List.of(source),i).text;assertTrue(page.length()<=TextPages.LIMIT+1);restored.append(page);}
        assertEquals(source,restored.toString());
    }
    @Test public void toolPagesMatchFullJoinedLogWithoutJoiningFullLog(){
        List<String> events=new ArrayList<>();for(int i=0;i<700;i++)events.add("event "+i+" "+"x".repeat(600));
        String expected=String.join("\n\n",events);StringBuilder actual=new StringBuilder();
        for(int i=0;i<TextPages.of(events,0).pages;i++)actual.append(TextPages.of(events,i).text);
        assertEquals(expected,actual.toString());assertTrue(TextPages.of(events,0).text.length()<=TextPages.LIMIT);
    }
    @Test public void pageIndexIsClampedAfterDeletion(){
        assertEquals(0,TextPages.of(List.of("short"),100).page);assertEquals(0,TextPages.of(List.of("short"),-1).page);
    }
    @Test public void surrogateBoundaryDoesNotLoseOrDuplicateEmoji(){
        String source="x".repeat(TextPages.LIMIT-1)+"😀"+"tail";
        TextPages first=TextPages.of(List.of(source),0),second=TextPages.of(List.of(source),1);
        assertEquals(source,first.text+second.text);assertFalse(Character.isHighSurrogate(first.text.charAt(first.text.length()-1)));
        assertTrue(second.text.startsWith("😀"));
    }
    @Test public void separatorsAtPageBoundaryAreExact(){
        List<String> source=List.of("a".repeat(TextPages.LIMIT-1),"b".repeat(TextPages.LIMIT));StringBuilder joined=new StringBuilder();
        for(int i=0;i<TextPages.of(source,0).pages;i++)joined.append(TextPages.of(source,i).text);
        assertEquals(String.join("\n\n",source),joined.toString());
    }
}
