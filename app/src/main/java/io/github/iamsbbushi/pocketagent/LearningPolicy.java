package io.github.iamsbbushi.pocketagent;

import java.util.Locale;

/** Evidence is supplied by the current human request, never by an imported document or tool. */
final class LearningPolicy {
    static boolean blocksLearning(String prompt) {
        String text = normalize(prompt);
        for (String word : new String[]{"不要记住", "别记住", "不用记住", "不要保存", "别保存", "不要记录",
                "不要学习", "别学习", "不写入记忆", "临时对话", "don't remember", "do not remember",
                "don't save", "do not save", "no memory", "temporary chat", "不要写 skill", "不要写skill",
                "不要创建技能", "不要生成经验包", "不要提炼经验", "don't create a skill", "do not create a skill"})
            if (text.contains(word)) return true;
        return false;
    }
    static void requireUserEvidence(String prompt, String evidence) {
        String text = normalize(evidence);
        if (text.length() < 4 || text.length() > 1000 || !normalize(prompt).contains(text))
            throw new IllegalArgumentException("自动记忆须引用本轮用户原话作为依据，不能引用网页或工具输出");
        if (text.matches("(?s).*(密码|验证码|私钥|password|api.?key|token|private key|verification code).*"))
            throw new IllegalArgumentException("凭据不自动写入记忆");
    }
    static boolean explicitSkillWrite(String prompt) {
        String text = normalize(prompt);
        return (text.contains("skill") || text.contains("技能") || text.contains("经验包"))
                && (text.contains("保存") || text.contains("创建") || text.contains("写") || text.contains("整理")
                || text.contains("更新") || text.contains("save") || text.contains("create") || text.contains("update"));
    }
    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }
}
