package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.LinearLayout;
import android.widget.ScrollView;

/** Vertical rows that can be reordered from a dedicated touch handle. */
@SuppressLint("ViewConstructor") // Created in code with the enclosing scroller and move callback.
final class ReorderableRows extends LinearLayout {
    interface MoveListener {
        void onMove(int from, int to);
    }

    private final ScrollView scroller;
    private final MoveListener listener;
    private final int slop;
    private final int edge;
    private final int scrollStep;
    private final int[] location = new int[2];
    private final Runnable autoScroll = this::scrollDrag;
    private View pickedRow;
    private boolean dragging;
    private float downY;
    private float fingerY;
    private float grabOffset;
    private int destination;

    ReorderableRows(Context context, ScrollView scroller, MoveListener listener) {
        super(context);
        this.scroller = scroller;
        this.listener = listener;
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        float density = getResources().getDisplayMetrics().density;
        edge = Math.round(44 * density);
        scrollStep = Math.round(8 * density);
        setOrientation(VERTICAL);
    }

    void bindHandle(View row, View handle) {
        handle.setOnTouchListener((view, event) -> {
            if (updateHandleTouch(row, view, event)) view.performClick();
            return true;
        });
    }

    /** Returns true when the completed gesture was a tap on the handle. */
    private boolean updateHandleTouch(View row, View handle, MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            pickedRow = row;
            fingerY = downY = event.getRawY();
            getLocationOnScreen(location);
            grabOffset = downY - location[1] - row.getTop();
            destination = indexOfChild(row);
            requestDisallowInterceptTouchEvent(true);
            handle.setPressed(true);
        } else if (pickedRow == row) {
            if (action == MotionEvent.ACTION_MOVE) {
                fingerY = event.getRawY();
                if (!dragging && Math.abs(fingerY - downY) > slop) {
                    dragging = true;
                    handle.setPressed(false);
                    row.setTranslationZ(edge / 8f);
                }
                if (dragging) {
                    positionDrag();
                    removeCallbacks(autoScroll);
                    if (scrollDirection() != 0) postOnAnimation(autoScroll);
                }
            } else if (action == MotionEvent.ACTION_UP) {
                boolean moved = dragging;
                if (moved) {
                    fingerY = event.getRawY();
                    positionDrag();
                }
                int from = indexOfChild(row);
                int to = destination;
                finishDrag();
                handle.setPressed(false);
                if (moved && from != to) listener.onMove(from, to);
                return !moved;
            } else if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN) {
                finishDrag();
                handle.setPressed(false);
            }
        }
        return false;
    }

    private void positionDrag() {
        getLocationOnScreen(location);
        int height = pickedRow.getHeight();
        float top = Math.max(0, Math.min(getHeight() - height, fingerY - location[1] - grabOffset));
        float midpoint = top + height / 2f;
        int from = indexOfChild(pickedRow);
        destination = from;
        pickedRow.setTranslationY(top - pickedRow.getTop());
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child == pickedRow) continue;
            float center = (child.getTop() + child.getBottom()) / 2f;
            float shift = 0;
            if (i < from && midpoint <= center) {
                destination = Math.min(i, destination);
                shift = height;
            } else if (i > from && midpoint >= center) {
                destination = i;
                shift = -height;
            }
            child.setTranslationY(shift);
        }
    }

    private int scrollDirection() {
        scroller.getLocationOnScreen(location);
        int viewportTop = location[1];
        int viewportBottom = viewportTop + scroller.getHeight();
        getLocationOnScreen(location);
        if (fingerY < viewportTop + edge && location[1] < viewportTop && scroller.canScrollVertically(-1)) return -1;
        if (fingerY > viewportBottom - edge && location[1] + getHeight() > viewportBottom
                && scroller.canScrollVertically(1)) return 1;
        return 0;
    }

    private void scrollDrag() {
        if (!dragging) return;
        int direction = scrollDirection();
        if (direction == 0) return;
        scroller.scrollBy(0, direction * scrollStep);
        positionDrag();
        postOnAnimation(autoScroll);
    }

    private void finishDrag() {
        removeCallbacks(autoScroll);
        if (pickedRow != null) pickedRow.setTranslationZ(0);
        for (int i = 0; i < getChildCount(); i++) getChildAt(i).setTranslationY(0);
        pickedRow = null;
        dragging = false;
        requestDisallowInterceptTouchEvent(false);
    }

    @Override protected void onDetachedFromWindow() {
        finishDrag();
        super.onDetachedFromWindow();
    }
}
