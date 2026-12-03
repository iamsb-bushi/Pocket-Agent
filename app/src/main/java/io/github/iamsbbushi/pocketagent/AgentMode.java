package io.github.iamsbbushi.pocketagent;

import java.util.Map;

/** One turn's capabilities, derived from the two existing persisted flags. */
enum AgentMode {
    CHAT("聊天 ▾", "聊天：问答 + 记忆 + 搜索，不操作手机"),
    PHONE("手机操作 ▾", "手机操作：问答 + 控件 / ADB"),
    WORK("全能 ▾", "全能：代码 / Linux + 控件 / ADB");

    final String buttonLabel, choiceLabel;

    AgentMode(String buttonLabel, String choiceLabel) {
        this.buttonLabel = buttonLabel;
        this.choiceLabel = choiceLabel;
    }

    static AgentMode from(boolean phoneMode, boolean workspaceMode) {
        // Legacy Workspace conversations gain combined capabilities without rewriting history.
        return workspaceMode ? WORK : phoneMode ? PHONE : CHAT;
    }

    static String[] choices() {
        AgentMode[] modes = values();
        String[] labels = new String[modes.length];
        for (int i = 0; i < modes.length; i++) labels[i] = modes[i].choiceLabel;
        return labels;
    }

    boolean phoneEnabled() { return this != CHAT; }
    boolean workspaceEnabled() { return this == WORK; }
    boolean requiresPhoneAtStartup() { return this == PHONE; }

    void applyEnvironment(Map<String, String> environment) {
        environment.put("PHONE_USE_ENABLED", phoneEnabled() ? "1" : "0");
        environment.put("PHONE_WORKSPACE_ENABLED", workspaceEnabled() ? "1" : "0");
    }

    String instructions(boolean phoneReady) {
        String mode = switch (this) {
            case CHAT -> "Chat mode: answer conversationally; searches, memory and Skills are available, "
                    + "but phone control, file modifications and Linux commands are disabled. ";
            case PHONE -> "Phone Use mode: phone_* controls are available for user-requested phone actions; "
                    + "search, memory, Skills and read-only code tools are available, but file modifications and Linux bash are disabled. ";
            case WORK -> "Work (all-in-one) mode: both native coding tools / local Linux commands AND phone_* tools are enabled. "
                    + "Combine workspace work, search and user-requested phone actions in the same turn without switching modes. "
                    + "Linux bash runs as the normal App UID; phone_shell separately requires authorized Shizuku and its settings switch. "
                    + "Use phone_get_capabilities to inspect available phone backends before operating the phone. ";
        };
        if (phoneEnabled() && !phoneReady) mode += "The selected phone backend is not authorized at turn startup. "
                + "Workspace / search / memory work may continue; phone actions must report real permission errors, "
                + "ask the user to authorize the backend, and never claim an unperformed phone operation succeeded. ";
        return mode + "These current-turn capabilities override earlier mode descriptions in this session. ";
    }
}
