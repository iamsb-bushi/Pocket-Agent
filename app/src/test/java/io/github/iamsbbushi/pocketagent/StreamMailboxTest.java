package io.github.iamsbbushi.pocketagent;
import org.junit.Test;
import static org.junit.Assert.*;

public class StreamMailboxTest {
    @Test public void burstSchedulesOnceAndKeepsLastSnapshot(){
        StreamMailbox m=new StreamMailbox();int schedules=0;
        for(int i=0;i<10000;i++)if(m.offer("text "+i,false))schedules++;
        assertEquals(1,schedules);assertEquals("text 9999",m.drain().text());
        assertTrue(m.offer("final",false));assertEquals("final",m.drain().text());
    }
    @Test public void reasoningAndAnswerAreIndependentAndEmptySnapshotIsNotLost(){
        StreamMailbox m=new StreamMailbox();assertTrue(m.offer("thought",true));assertFalse(m.offer("",false));
        StreamMailbox.Batch b=m.drain();assertEquals("thought",b.reasoning());assertEquals("",b.text());
        assertNull(m.drain().text());assertNull(m.drain().reasoning());
    }
    @Test public void producerAndConsumerDoNotLoseFinalSnapshot() throws Exception {
        StreamMailbox m=new StreamMailbox();Thread producer=new Thread(()->{for(int i=0;i<10000;i++)m.offer(""+i,false);});
        producer.start();while(producer.isAlive())m.drain();producer.join();
        m.offer("terminal",false);assertEquals("terminal",m.drain().text());
    }
}
