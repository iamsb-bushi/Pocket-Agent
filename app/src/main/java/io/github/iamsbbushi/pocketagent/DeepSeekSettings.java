package io.github.iamsbbushi.pocketagent;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputFilter;
import android.text.SpannableString;
import android.text.method.LinkMovementMethod;
import android.text.method.PasswordTransformationMethod;
import android.text.style.URLSpan;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** Phone UI for configuring the user's separately billed DeepSeek API credential. */
public final class DeepSeekSettings {
    private static final String PRICING_URL = "https://api-docs.deepseek.com/quick_start/pricing/";
    private static final ExecutorService STORE_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "deepseek-credential-store");
        thread.setDaemon(true);
        return thread;
    });

    private DeepSeekSettings() {}

    /** Opens the DeepSeek API-key settings dialog. Call this from the Activity UI thread. */
    public static void show(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        show(activity, new DeepSeekCredentialStore(activity.getApplicationContext()));
    }

    /** The injected store is used by isolated instrumentation fixtures. */
    static AlertDialog show(Activity activity, DeepSeekCredentialStore credentialStore) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return null;

        final int horizontalPadding = dp(activity, 24);
        final int verticalPadding = dp(activity, 8);
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(horizontalPadding, verticalPadding, horizontalPadding, 0);

        TextView explanation = new TextView(activity);
        explanation.setText("本应用仅连接 DeepSeek 官方 API，使用时需要你自己提供 API Key。聊天、OCR 和上下文压缩均按量计费，具体价格以官方页面为准。");
        explanation.setTextSize(16);
        content.addView(explanation, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView pricingLink = new TextView(activity);
        SpannableString linkText = new SpannableString("查看 DeepSeek 官方 API 定价");
        linkText.setSpan(new URLSpan(PRICING_URL), 0, linkText.length(), SpannableString.SPAN_EXCLUSIVE_EXCLUSIVE);
        pricingLink.setText(linkText);
        pricingLink.setTextSize(14);
        pricingLink.setMovementMethod(LinkMovementMethod.getInstance());
        pricingLink.setPadding(0, dp(activity, 10), 0, dp(activity, 8));
        content.addView(pricingLink, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        EditText keyInput = new EditText(activity);
        keyInput.setSingleLine(true);
        keyInput.setHint("输入 DeepSeek API Key");
        keyInput.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        keyInput.setTransformationMethod(null);
        keyInput.setEnabled(false);
        keyInput.setTag("deepseek-api-key");
        keyInput.setSaveEnabled(false);
        keyInput.setImeOptions(EditorInfo.IME_ACTION_DONE);
        keyInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(512)});
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            keyInput.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        }
        content.addView(keyInput, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        CheckBox reveal = new CheckBox(activity);
        reveal.setText("显示 API Key");
        reveal.setTag("deepseek-reveal-key");
        reveal.setChecked(true);
        reveal.setOnCheckedChangeListener((button, checked) -> {
            int position = keyInput.getSelectionStart();
            keyInput.setTransformationMethod(checked ? null : PasswordTransformationMethod.getInstance());
            if (position >= 0) keyInput.setSelection(Math.min(position, keyInput.length()));
        });
        content.addView(reveal);

        TextView status = new TextView(activity);
        status.setTextSize(13);
        status.setPadding(0, dp(activity, 6), 0, 0);
        content.addView(status, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle("DeepSeek API 设置")
                .setView(content)
                .setPositiveButton("保存", null)
                .setNeutralButton("清除 API Key", null)
                .setNegativeButton("关闭", null)
                .create();
        dialog.setOnDismissListener(ignored -> keyInput.getText().clear());
        dialog.setOnShowListener(ignored -> {
            Button saveButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            Button clearButton = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
            AtomicInteger operation = new AtomicInteger();

            saveButton.setOnClickListener(view -> {
                char[] entered = readAndClear(keyInput);
                int start = 0;
                int end = entered.length;
                while (start < end && Character.isWhitespace(entered[start])) start++;
                while (end > start && Character.isWhitespace(entered[end - 1])) end--;
                char[] trimmed = start == 0 && end == entered.length
                        ? entered : Arrays.copyOfRange(entered, start, end);
                if (trimmed != entered) Arrays.fill(entered, '\0');

                final int token = operation.incrementAndGet();
                if (trimmed.length == 0) {
                    Arrays.fill(trimmed, '\0');
                    setBusy(status, saveButton, clearButton, true, "正在检查设置状态…");
                    STORE_EXECUTOR.execute(() -> {
                        try {
                            boolean configured = credentialStore.hasKey();
                            postIfActive(activity, dialog, () -> {
                                if (operation.get() != token) return;
                                setBusy(status, saveButton, clearButton, false, configured
                                        ? "输入为空；已保存的 API Key 保持不变。"
                                        : "尚未设置 API Key。请输入密钥后保存。"
                                );
                            });
                        } catch (Exception ignoredError) {
                            postIfActive(activity, dialog, () -> {
                                if (operation.get() != token) return;
                                setBusy(status, saveButton, clearButton, false, "无法读取设置状态，请稍后重试。");
                            });
                        }
                    });
                    return;
                }

                setBusy(status, saveButton, clearButton, true, "正在保存 API Key…");
                STORE_EXECUTOR.execute(() -> {
                    try {
                        String key = new String(trimmed);
                        Arrays.fill(trimmed, '\0');
                        credentialStore.save(key);
                        postIfActive(activity, dialog, () -> {
                            if (operation.get() != token) return;
                            keyInput.setText(key);
                            setBusy(status, saveButton, clearButton, false, "API Key 已保存在本机应用数据中（明文）。");
                        });
                    } catch (Exception ignoredError) {
                        Arrays.fill(trimmed, '\0');
                        postIfActive(activity, dialog, () -> {
                            if (operation.get() != token) return;
                            setBusy(status, saveButton, clearButton, false, "保存失败，请检查设置后重试。");
                        });
                    }
                });
            });

            clearButton.setOnClickListener(view -> {
                final int token = operation.incrementAndGet();
                setBusy(status, saveButton, clearButton, true, "正在清除 API Key…");
                STORE_EXECUTOR.execute(() -> {
                    try {
                        credentialStore.clear();
                        postIfActive(activity, dialog, () -> {
                            if (operation.get() != token) return;
                            keyInput.setText("");
                            setBusy(status, saveButton, clearButton, false, "已清除保存的 DeepSeek API Key。");
                        });
                    } catch (Exception ignoredError) {
                        postIfActive(activity, dialog, () -> {
                            if (operation.get() != token) return;
                            setBusy(status, saveButton, clearButton, false, "清除失败，请稍后重试。");
                        });
                    }
                });
            });

            setBusy(status, saveButton, clearButton, true, "正在读取设置状态…");
            final int token = operation.incrementAndGet();
            STORE_EXECUTOR.execute(() -> {
                try {
                    String saved = credentialStore.load();
                    postIfActive(activity, dialog, () -> {
                        if (operation.get() != token) return;
                        keyInput.setText(saved == null ? "" : saved);
                        keyInput.setEnabled(true);
                        setBusy(status, saveButton, clearButton, false, saved != null
                                ? "API Key 已设置；本机以明文保存。"
                                : "尚未设置 API Key。");
                    });
                } catch (Exception ignoredError) {
                    postIfActive(activity, dialog, () -> {
                        if (operation.get() != token) return;
                        keyInput.setEnabled(true);
                        setBusy(status, saveButton, clearButton, false, "无法读取旧密钥；可重新填写并保存。");
                    });
                }
            });
        });

        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        return dialog;
    }

    private static char[] readAndClear(EditText input) {
        int length = input.length();
        char[] chars = new char[length];
        android.text.TextUtils.getChars(input.getText(), 0, length, chars, 0);
        input.getText().clear();
        return chars;
    }

    private static void setBusy(TextView status, Button save, Button clear, boolean busy, String message) {
        status.setText(message);
        save.setEnabled(!busy);
        clear.setEnabled(!busy);
    }

    private static void postIfActive(Activity activity, AlertDialog dialog, Runnable action) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        activity.runOnUiThread(() -> {
            if (activity.isFinishing() || activity.isDestroyed() || !dialog.isShowing()) return;
            action.run();
        });
    }

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
