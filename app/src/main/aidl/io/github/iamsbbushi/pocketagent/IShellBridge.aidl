package io.github.iamsbbushi.pocketagent;

interface IShellBridge {
    void destroy() = 16777114;
    String execute(String command, int timeoutMs, int outputBytes) = 1;
    void cancelAll() = 2;
}
