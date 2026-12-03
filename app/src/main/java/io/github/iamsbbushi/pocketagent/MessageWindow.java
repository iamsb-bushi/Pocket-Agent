package io.github.iamsbbushi.pocketagent;

/** Display window only. Never truncates history, persisted messages or model context. */
final class MessageWindow {
    static final int SIZE=16;
    final int start,end,total;
    MessageWindow(int total,boolean latest,int requestedEnd){
        this.total=Math.max(0,total);end=latest?this.total:Math.max(0,Math.min(requestedEnd,this.total));
        start=Math.max(0,end-SIZE);
    }
    boolean older(){return start>0;}
    boolean newer(){return end<total;}
}
