package io.github.iamsbbushi.pocketagent;

import android.graphics.Color;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.text.style.URLSpan;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Small native Markdown renderer: headings, lists, emphasis, links and code, all selectable. */
final class MarkdownText {
    private static final Pattern INLINE = Pattern.compile("(`[^`\\n]+`)|(\\*\\*[^*\\n]+\\*\\*)|(\\[[^]\\n]+\\]\\(https?://[^)\\s]+\\))");

    static CharSequence render(String source) {
        SpannableStringBuilder output = new SpannableStringBuilder();
        boolean fenced = false;
        String[] lines = source.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.trim().startsWith("```")) { fenced = !fenced; continue; }
            int start = output.length();
            if (fenced) {
                output.append(line);
                span(output, new TypefaceSpan("monospace"), start, output.length());
                span(output, new BackgroundColorSpan(Color.rgb(241, 244, 249)), start, output.length());
            } else {
                boolean heading = line.matches("#{1,6} .*"), quote = line.startsWith("> ");
                if (heading) line = line.replaceFirst("^#{1,6} +", "");
                if (quote) line = "│ " + line.substring(2);
                line = line.replaceFirst("^[-*] +", "• ");
                inline(output, line);
                if (heading) {
                    span(output, new StyleSpan(Typeface.BOLD), start, output.length());
                    span(output, new RelativeSizeSpan(1.15f), start, output.length());
                }
                if (quote) span(output, new ForegroundColorSpan(Color.rgb(104, 114, 131)), start, output.length());
            }
            if (i < lines.length - 1) output.append('\n');
        }
        return output;
    }

    private static void inline(SpannableStringBuilder output, String line) {
        Matcher matcher = INLINE.matcher(line);
        int previous = 0;
        while (matcher.find()) {
            output.append(line, previous, matcher.start());
            String match = matcher.group();
            int start = output.length();
            if (match.startsWith("`")) {
                output.append(match.substring(1, match.length() - 1));
                span(output, new TypefaceSpan("monospace"), start, output.length());
                span(output, new BackgroundColorSpan(Color.rgb(236, 239, 247)), start, output.length());
            } else if (match.startsWith("**")) {
                output.append(match.substring(2, match.length() - 2));
                span(output, new StyleSpan(Typeface.BOLD), start, output.length());
            } else {
                int divider = match.indexOf("](");
                output.append(match.substring(1, divider));
                span(output, new URLSpan(match.substring(divider + 2, match.length() - 1)), start, output.length());
            }
            previous = matcher.end();
        }
        output.append(line, previous, line.length());
    }

    private static void span(SpannableStringBuilder text, Object span, int start, int end) {
        if (end > start) text.setSpan(span, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
}
