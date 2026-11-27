package com.tinghe.music;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

final class FlowWrapLayout extends ViewGroup {
    private final int hGap;
    private final int vGap;

    FlowWrapLayout(Context context, int hGapPx, int vGapPx) {
        super(context);
        this.hGap = hGapPx;
        this.vGap = vGapPx;
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int maxWidth = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED
                ? Integer.MAX_VALUE : MeasureSpec.getSize(widthMeasureSpec);
        int usableW = Math.max(1, maxWidth - getPaddingLeft() - getPaddingRight());
        int x = 0;
        int y = getPaddingTop();
        int rowHeight = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            measureChild(child, MeasureSpec.makeMeasureSpec(usableW, MeasureSpec.AT_MOST),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            int cw = child.getMeasuredWidth();
            int ch = child.getMeasuredHeight();
            if (x > 0 && x + cw > usableW) {
                x = 0;
                y += rowHeight + vGap;
                rowHeight = 0;
            }
            x += cw + hGap;
            rowHeight = Math.max(rowHeight, ch);
        }
        int totalHeight = y + rowHeight + getPaddingBottom();
        setMeasuredDimension(resolveSize(maxWidth, widthMeasureSpec), resolveSize(totalHeight, heightMeasureSpec));
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int usableW = Math.max(1, (r - l) - getPaddingLeft() - getPaddingRight());
        int x = 0;
        int y = getPaddingTop();
        int rowHeight = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            int cw = child.getMeasuredWidth();
            int ch = child.getMeasuredHeight();
            if (x > 0 && x + cw > usableW) {
                x = 0;
                y += rowHeight + vGap;
                rowHeight = 0;
            }
            int left = getPaddingLeft() + x;
            child.layout(left, y, left + cw, y + ch);
            x += cw + hGap;
            rowHeight = Math.max(rowHeight, ch);
        }
    }
}
