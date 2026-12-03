package io.github.iamsbbushi.pocketagent;

import android.content.Context;
import android.content.SharedPreferences;

public final class Prefs {
    private static final String FILE = "opencode_free_settings";
    private static final String PROXY_HOST = "proxy_host";
    private static final String PROXY_PORT = "proxy_port";
    private static final String ROUTE_PREFIX = "route_proxy_";

    private final SharedPreferences preferences;

    public Prefs(Context context) {
        preferences = context.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public String proxyHost() {
        return preferences.getString(PROXY_HOST, "127.0.0.1");
    }

    public int proxyPort() {
        return preferences.getInt(PROXY_PORT, 10808);
    }

    public void saveProxy(String host, int port) {
        preferences.edit().putString(PROXY_HOST, host).putInt(PROXY_PORT, port).apply();
    }

    public boolean useProxy(String modelId) {
        return preferences.getBoolean(ROUTE_PREFIX + modelId, false);
    }

    public void setUseProxy(String modelId, boolean value) {
        preferences.edit().putBoolean(ROUTE_PREFIX + modelId, value).apply();
    }

    public String phoneBackend() {
        return preferences.getString("phone_backend", "auto");
    }

    public void setPhoneBackend(String backend) {
        if (!"auto".equals(backend) && !"accessibility".equals(backend) && !"shizuku".equals(backend) && !"root".equals(backend))
            throw new IllegalArgumentException("未知手机控制后端");
        preferences.edit().putString("phone_backend", backend).apply();
    }

    public boolean shellEnabled() {
        return preferences.getBoolean("shizuku_agent_shell", true);
    }

    public void setShellEnabled(boolean enabled) {
        preferences.edit().putBoolean("shizuku_agent_shell", enabled).apply();
    }

    public boolean memoryEnabled() { return preferences.getBoolean("memory_enabled", true); }
    public boolean aiTitlesEnabled() { return preferences.getBoolean("ai_titles_enabled", true); }
    public void setAiTitlesEnabled(boolean enabled) { preferences.edit().putBoolean("ai_titles_enabled", enabled).apply(); }
    public boolean phoneGlowEnabled(){return preferences.getBoolean("phone_glow",true);}
    public void setPhoneGlowEnabled(boolean value){preferences.edit().putBoolean("phone_glow",value).apply();}
    public boolean ocrEnabled(){return preferences.getBoolean("vision_ocr",false);}
    public void setOcrEnabled(boolean value){preferences.edit().putBoolean("vision_ocr",value).apply();}
    public String ocrModelId(){
        String preferred=preferences.getString("vision_ocr_model",DeepSeekProvider.FLASH);
        for(ModelRegistry.Model model:ModelRegistry.visionModels())if(model.id.equals(preferred))return preferred;
        java.util.List<ModelRegistry.Model> available=ModelRegistry.visionModels();
        return available.isEmpty()?preferred:available.get(0).id;
    }
    public void setOcrModelId(String id){if(!ModelRegistry.visionModels().stream().anyMatch(m->m.id.equals(id)))throw new IllegalArgumentException("请选择支持图像的 OCR 模型");preferences.edit().putString("vision_ocr_model",id).apply();}
    boolean flush() { return preferences.edit().commit(); }
    boolean legacyHistorySeeded() { return preferences.getBoolean("legacy_history_seeded", false); }
    void markHistorySeeded() { preferences.edit().putBoolean("legacy_history_seeded", true).commit(); }
    public void setMemoryEnabled(boolean enabled) { preferences.edit().putBoolean("memory_enabled", enabled).commit(); }
    public boolean autoMemoryEnabled() { return preferences.getBoolean("auto_memory_enabled", true); }
    public void setAutoMemoryEnabled(boolean enabled) { preferences.edit().putBoolean("auto_memory_enabled", enabled).commit(); }
    public boolean skillsEnabled() { return preferences.getBoolean("skills_enabled", true); }
    public void setSkillsEnabled(boolean enabled) { preferences.edit().putBoolean("skills_enabled", enabled).commit(); }
    public boolean autoSkillsEnabled() { return preferences.getBoolean("auto_skills_enabled", true); }
    public void setAutoSkillsEnabled(boolean enabled) { preferences.edit().putBoolean("auto_skills_enabled", enabled).commit(); }
    public boolean learningForConversation(String id) { return !preferences.getBoolean("learning_disabled_" + id, false); }
    public void setLearningForConversation(String id, boolean enabled) { preferences.edit().putBoolean("learning_disabled_" + id, !enabled).commit(); }
    public boolean historyMemoryEnabled() { return preferences.getBoolean("history_memory_enabled", true); }
    public void setHistoryMemoryEnabled(boolean enabled) { preferences.edit().putBoolean("history_memory_enabled", enabled).commit(); }
    public boolean searchEnabled() { return preferences.getBoolean("search_enabled", true); }
    public void setSearchEnabled(boolean enabled) { preferences.edit().putBoolean("search_enabled", enabled).commit(); }
    public String searchProvider() { return preferences.getString("search_provider", "auto"); }
    public void setSearchProvider(String value) {
        if (!java.util.List.of("auto", "exa", "parallel").contains(value)) throw new IllegalArgumentException("未知搜索后端");
        preferences.edit().putString("search_provider", value).commit();
    }
    public boolean searchProxy() { return preferences.getBoolean("search_proxy", false); }
    public void setSearchProxy(boolean enabled) { preferences.edit().putBoolean("search_proxy", enabled).commit(); }
    public String draft(String id) { return preferences.getString("draft_" + id, ""); }
    public void saveDraft(String id, String text) {
        preferences.edit().putString("draft_" + id, text.length() > 16000 ? text.substring(0, 16000) : text).apply();
    }
    public boolean clearConversationState(String id) {
        return preferences.edit().remove("draft_" + id).remove("learning_disabled_" + id).commit();
    }
}
