package io.github.iamsbbushi.pocketagent;

/** Latest full native snapshots, at most one scheduled main-thread consumer. */
final class StreamMailbox {
    record Batch(String text, String reasoning) {}
    private String text, reasoning;
    private boolean scheduled;
    synchronized boolean offer(String value, boolean thought) {
        if (thought) reasoning=value; else text=value;
        if (scheduled) return false;
        scheduled=true; return true;
    }
    synchronized Batch drain() {
        Batch result=new Batch(text,reasoning);
        text=null; reasoning=null; scheduled=false;
        return result;
    }
}
