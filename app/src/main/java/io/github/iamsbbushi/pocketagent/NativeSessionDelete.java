package io.github.iamsbbushi.pocketagent;

import android.content.Context;
import org.json.JSONObject;
import java.io.IOException;
import java.util.List;

/** Use OpenCode's own local session command; never mutate its SQLite database directly. */
final class NativeSessionDelete {
    static void delete(Context context, String sessionId) throws Exception {
        if (sessionId == null || sessionId.isBlank()) return;
        if (!sessionId.matches("ses_[A-Za-z0-9]{8,80}")) throw new IllegalArgumentException("原生 Session ID 无效，未删除任何内容");
        if (PhoneAgentService.isRunning() || NativeContextCompactor.isRunning()) throw new IllegalStateException("请先等待当前任务结束");
        RuntimeBootstrap.Paths paths = RuntimeBootstrap.prepare(context, "phone-project");
        // The command below is local-only; builder still validates its placeholder model.
        ProcessBuilder builder = RuntimeBootstrap.builder(paths, DeepSeekProvider.FLASH, null, "");
        builder.command().clear();
        builder.command().addAll(List.of(paths.loader.getAbsolutePath(), "--library-path", paths.libraryDir.getAbsolutePath(),
                paths.binary.getAbsolutePath(), "session", "delete", sessionId));
        for (String key : List.of("HTTP_PROXY", "HTTPS_PROXY", "http_proxy", "https_proxy", "ALL_PROXY", "all_proxy"))
            builder.environment().remove(key);
        JSONObject result = new ShellCommandRunner(Process::destroyForcibly).run(RuntimeBootstrap.start(builder), 30000, 8192);
        if (!result.optBoolean("ok") && !alreadyAbsent(result.optString("output"),sessionId)) throw new IOException("OpenCode 原生会话未删除，App 对话仍保留：" +
                result.optString("output", "退出码 " + result.optInt("exit_code")));
    }

    /** Pinned CLI's exact NotFound result: makes a partially completed multi-session delete retryable. */
    static boolean alreadyAbsent(String output,String sessionId) {
        String plain=output.replaceAll("\u001b\\[[0-9;]*[A-Za-z]","");
        return java.util.regex.Pattern.compile("(?m)^(?:Error: )?Session not found: "
                +java.util.regex.Pattern.quote(sessionId)+"\\s*$").matcher(plain).find();
    }
}
