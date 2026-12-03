package io.github.iamsbbushi.pocketagent;
import org.junit.Test;
import static org.junit.Assert.*;

public class UiStallDetectorTest {
    @Test public void onlyOnePingAndNoIdleFalseAlarm(){UiStallDetector d=new UiStallDetector();assertEquals(0,d.capture(1000));assertTrue(d.ping(1000));assertFalse(d.ping(1100));assertEquals(0,d.capture(1499));assertEquals(100,d.acknowledge(1100));assertEquals(0,d.capture(9000));}
    @Test public void delayedMainGetsAtMostThreeSpacedCaptures(){UiStallDetector d=new UiStallDetector();d.ping(0);assertEquals(500,d.capture(500));assertEquals(0,d.capture(501));assertEquals(1500,d.capture(1500));assertEquals(2500,d.capture(2500));assertEquals(0,d.capture(10000));assertEquals(12000,d.acknowledge(12000));assertTrue(d.ping(13000));assertEquals(500,d.capture(13500));}
    @Test public void pauseResetDiscardsOldDelay(){UiStallDetector d=new UiStallDetector();d.ping(1);d.reset();assertEquals(0,d.capture(100000));assertEquals(0,d.acknowledge(100000));assertTrue(d.ping(100001));}
}
