package com.gtnhflow.platform.ui;

/** Half-open bounds shared by the layout, painting and hit testing. */
final class PanelRect {
    final int x, y, w, h;

    PanelRect(int x, int y, int w, int h) {
        this.x = x;
        this.y = y;
        this.w = Math.max(0, w);
        this.h = Math.max(0, h);
    }

    int right() { return x + w; }
    int end() { return y + h; }
    boolean contains(int px, int py) { return px >= x && px < right() && py >= y && py < end(); }

    PanelRect intersect(PanelRect other) {
        int left = Math.max(x, other.x), top = Math.max(y, other.y);
        return new PanelRect(left, top, Math.min(right(), other.right()) - left, Math.min(end(), other.end()) - top);
    }

    boolean empty() { return w <= 0 || h <= 0; }

    boolean encloses(PanelRect r) {
        return r.x >= x && r.y >= y && r.right() <= right() && r.end() <= end();
    }

    PanelRect top(int n) { return new PanelRect(x, y, w, Math.min(n, h)); }
    PanelRect bottom(int n) { return new PanelRect(x, end() - Math.min(n, h), w, Math.min(n, h)); }
    PanelRect left(int n) { return new PanelRect(x, y, Math.min(n, w), h); }
    PanelRect right(int n) { return new PanelRect(right() - Math.min(n, w), y, Math.min(n, w), h); }
    PanelRect below(int n) { return bottom(h - n); }
    PanelRect above(int n) { return top(h - n); }
    PanelRect after(int n) { return right(w - n); }
    PanelRect before(int n) { return left(w - n); }
    PanelRect pad(int n) { return pad(n, n); }
    PanelRect pad(int dx, int dy) { return new PanelRect(x + dx, y + dy, w - 2 * dx, h - 2 * dy); }

    PanelRect center(int width, int height) {
        return new PanelRect(x + (w - width) / 2, y + (h - height) / 2, width, height);
    }

    PanelRect column(int index, int count, int gap) {
        int a = (w + gap) * index / count;
        return after(a).left((w + gap) * (index + 1) / count - gap - a);
    }

    PanelRect row(int index, int count, int gap) {
        int a = (h + gap) * index / count;
        return below(a).top((h + gap) * (index + 1) / count - gap - a);
    }
}
