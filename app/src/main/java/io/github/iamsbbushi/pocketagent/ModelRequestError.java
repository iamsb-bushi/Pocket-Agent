package io.github.iamsbbushi.pocketagent;

import org.json.JSONObject;

/** Preserve actual provider errors without conflating access, billing and network failures. */
final class ModelRequestError {
    static String describe(JSONObject error) {
        if (error == null) return "模型返回未知错误";
        if ("provider.content-filter".equals(error.optString("type")))
            return "DeepSeek 内容安全审核未通过，已移除本次输出。";
        JSONObject data = error.optJSONObject("data");
        String message = data == null ? "" : data.optString("message");
        if (message.isEmpty()) message = error.optString("message");
        return message.isEmpty() ? "模型请求失败" : message;
    }
}
