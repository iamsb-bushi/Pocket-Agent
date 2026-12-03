package io.github.iamsbbushi.pocketagent;
import org.junit.Test;
import static org.junit.Assert.*;

public class MessageWindowTest {
    @Test public void latestBoundsViewCountNotStoredHistory(){MessageWindow w=new MessageWindow(70,true,0);assertEquals(54,w.start);assertEquals(70,w.end);assertTrue(w.older());assertFalse(w.newer());}
    @Test public void earlierPageStaysAnchoredWhenNewMessagesArrive(){MessageWindow w=new MessageWindow(72,false,54);assertEquals(38,w.start);assertEquals(54,w.end);assertTrue(w.newer());}
    @Test public void everyMessageIsReachableExactlyOnceWalkingBack(){int end=70,count=0;while(end>0){MessageWindow w=new MessageWindow(70,false,end);assertTrue(w.end-w.start<=16);count+=w.end-w.start;end=w.start;}assertEquals(70,count);}
    @Test public void emptyAndDeletedHistoryAreClamped(){MessageWindow w=new MessageWindow(0,true,5);assertEquals(0,w.end);assertEquals(0,w.start);w=new MessageWindow(3,false,100);assertEquals(3,w.end);assertEquals(0,w.start);}
}
