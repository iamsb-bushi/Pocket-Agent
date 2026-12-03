package io.github.iamsbbushi.pocketagent;

/** Monotonic heartbeat accounting. Only one ping can be outstanding. */
final class UiStallDetector {
    static final long THRESHOLD_MS=500;
    private long pending=-1,lastCapture=-1;
    private int captures;
    void reset(){pending=-1;lastCapture=-1;captures=0;}
    boolean ping(long now){if(pending>=0)return false;pending=now;lastCapture=-1;captures=0;return true;}
    long acknowledge(long now){long delay=pending<0?0:Math.max(0,now-pending);reset();return delay;}
    long capture(long now){
        if(pending<0||now-pending<THRESHOLD_MS||captures>=3||lastCapture>=0&&now-lastCapture<1000)return 0;
        lastCapture=now;captures++;return now-pending;
    }
}
