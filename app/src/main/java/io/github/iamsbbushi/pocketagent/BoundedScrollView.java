package io.github.iamsbbushi.pocketagent;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.widget.ScrollView;

/** Keep attachment drafts scrollable without covering the composer when the keyboard opens. */
public final class BoundedScrollView extends ScrollView {
    public BoundedScrollView(Context context, AttributeSet attrs) { super(context, attrs); }
    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int cap = Math.round(112 * getResources().getDisplayMetrics().density);
        int mode = View.MeasureSpec.getMode(heightSpec), size = View.MeasureSpec.getSize(heightSpec);
        if (mode != View.MeasureSpec.UNSPECIFIED) cap = Math.min(cap, size);
        super.onMeasure(widthSpec, View.MeasureSpec.makeMeasureSpec(cap, View.MeasureSpec.AT_MOST));
    }
}
