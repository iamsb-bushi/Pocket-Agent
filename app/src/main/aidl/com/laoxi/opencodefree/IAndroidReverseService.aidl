package com.laoxi.opencodefree;
interface IAndroidReverseService {
    String execute(String action, String args, String requestId);
    void cancel(String requestId);
}
