package io.github.iamsbbushi.pocketagent;

import org.json.JSONObject;
import org.junit.Test;
import java.util.HashMap;
import java.util.Map;
import static org.junit.Assert.*;

public class AgentModeTest {
    @Test public void oldFlagsResolveToOneConsistentMode() {
        assertEquals(AgentMode.CHAT, AgentMode.from(false, false));
        assertEquals(AgentMode.PHONE, AgentMode.from(true, false));
        assertEquals(AgentMode.WORK, AgentMode.from(false, true));
        assertEquals(AgentMode.WORK, AgentMode.from(true, true));
    }

    @Test public void workHasBothCapabilitiesButChatAndPhoneRemainRestricted() {
        assertFalse(AgentMode.CHAT.phoneEnabled()); assertFalse(AgentMode.CHAT.workspaceEnabled());
        assertTrue(AgentMode.PHONE.phoneEnabled()); assertFalse(AgentMode.PHONE.workspaceEnabled());
        assertTrue(AgentMode.WORK.phoneEnabled()); assertTrue(AgentMode.WORK.workspaceEnabled());
    }

    @Test public void missingPhoneAuthorizationDoesNotBlockWorkStartup() {
        assertFalse(AgentMode.CHAT.requiresPhoneAtStartup());
        assertFalse(AgentMode.WORK.requiresPhoneAtStartup());
        assertTrue(AgentMode.PHONE.requiresPhoneAtStartup());
        String prompt = AgentMode.WORK.instructions(false);
        assertTrue(prompt, prompt.contains("not authorized"));
        assertTrue(prompt, prompt.contains("Workspace / search / memory work may continue"));
        assertTrue(prompt, prompt.contains("never claim an unperformed phone operation succeeded"));
    }

    @Test public void workEnvironmentEnablesBothWithoutChangingOtherSettings() {
        Map<String, String> env = new HashMap<>();
        env.put("HTTPS_PROXY", "http://127.0.0.1:1234"); env.put("PHONE_SEARCH_ENABLED", "0");
        AgentMode.WORK.applyEnvironment(env);
        assertEquals("1", env.get("PHONE_USE_ENABLED")); assertEquals("1", env.get("PHONE_WORKSPACE_ENABLED"));
        assertEquals("0", env.get("PHONE_SEARCH_ENABLED")); assertEquals("http://127.0.0.1:1234", env.get("HTTPS_PROXY"));
    }

    @Test public void changingModesClearsStaleEnvironmentFlags() {
        Map<String, String> env = new HashMap<>(); AgentMode.WORK.applyEnvironment(env);
        AgentMode.PHONE.applyEnvironment(env);
        assertEquals("1", env.get("PHONE_USE_ENABLED")); assertEquals("0", env.get("PHONE_WORKSPACE_ENABLED"));
        AgentMode.CHAT.applyEnvironment(env);
        assertEquals("0", env.get("PHONE_USE_ENABLED")); assertEquals("0", env.get("PHONE_WORKSPACE_ENABLED"));
        assertTrue(AgentMode.CHAT.instructions(true).contains("phone control, file modifications and Linux commands are disabled"));
    }

    @Test public void legacyWorkspaceConversationGainsWorkWithoutRewritingStoredFlags() throws Exception {
        JSONObject old = new JSONObject("{\"id\":\"legacy\",\"title\":\"work\",\"model\":\"big-pickle\",\"session\":\"ses_legacy\",\"phone_mode\":false,\"workspace_mode\":true,\"messages\":[]}");
        ChatStore.Conversation chat = ChatStore.Conversation.from(old);
        assertEquals(AgentMode.WORK, chat.mode()); assertTrue(chat.mode().phoneEnabled());
        assertFalse(chat.phoneMode); assertTrue(chat.workspaceMode);
        assertEquals("ses_legacy", chat.toJson().getString("session"));
        assertFalse(chat.toJson().getBoolean("phone_mode"));
        assertTrue(ChatStore.Conversation.from(chat.toJson()).mode().phoneEnabled());
    }

    @Test public void uiModeSelectionPersistsAndKeepsTheSameNativeSession() throws Exception {
        ChatStore.Conversation chat = ChatStore.Conversation.from(new JSONObject("{\"id\":\"test\",\"model\":\"big-pickle\",\"session\":\"ses_same\"}"));
        for (AgentMode mode : AgentMode.values()) {
            chat.setMode(mode);
            assertEquals(mode, chat.mode());
            assertEquals(mode, ChatStore.Conversation.from(chat.toJson()).mode());
            assertEquals("ses_same", chat.sessionId);
        }
        assertEquals(3, AgentMode.choices().length);
        assertTrue(AgentMode.choices()[1].startsWith("手机操作："));
        assertTrue(AgentMode.choices()[2].startsWith("全能："));
    }
}
