package io.github.iamsbbushi.pocketagent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** The app supports only explicitly selected, paid DeepSeek API models. */
public final class ModelRegistry {
    public enum Protocol { CHAT_COMPLETIONS, RESPONSES, NATIVE }

    public static final class Model {
        public final String id, name;
        public final Protocol protocol;
        public final boolean vision;
        Model(String id, String name, Protocol protocol) { this(id, name, protocol, false); }
        Model(String id, String name, Protocol protocol, boolean vision) {
            this.id = id; this.name = name; this.protocol = protocol; this.vision = vision;
        }
        @Override public String toString() { return name + " · " + id; }
    }

    private static final List<Model> MODELS = Collections.unmodifiableList(List.of(
            new Model(DeepSeekProvider.FLASH, "【付费】DeepSeek Flash", Protocol.NATIVE, true),
            new Model(DeepSeekProvider.PRO, "【付费】DeepSeek V4 Pro", Protocol.NATIVE, false)));

    private ModelRegistry() {}
    public static List<Model> all() { return MODELS; }

    /** No remote catalog is allowed to add providers or replace the paid-only list. */
    static synchronized void update(List<Model> ignored) {
        throw new UnsupportedOperationException("本版本只支持 DeepSeek 官方付费模型");
    }

    public static Model find(String id) {
        if (id == null) return null;
        for (Model model : MODELS) if (model.id.equals(id)) return model;
        return null;
    }

    public static List<Model> visionModels() {
        List<Model> result = new ArrayList<>();
        for (Model model : MODELS) if (model.vision) result.add(model);
        return Collections.unmodifiableList(result);
    }

    /** Metadata only; this does not expose a local model API. */
    public static JSONObject openAiModelList() throws JSONException {
        JSONArray data = new JSONArray();
        for (Model model : MODELS) data.put(new JSONObject().put("id", model.id)
                .put("object", "model").put("owned_by", "deepseek"));
        return new JSONObject().put("object", "list").put("data", data);
    }
}
