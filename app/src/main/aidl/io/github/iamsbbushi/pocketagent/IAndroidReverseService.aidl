package io.github.iamsbbushi.pocketagent;
interface IAndroidReverseService {
    String execute(String action, String args, String requestId);
    void cancel(String requestId);
}
