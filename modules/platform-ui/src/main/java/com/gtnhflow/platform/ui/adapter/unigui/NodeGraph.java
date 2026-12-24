/*
 * UniGUI 1.8.1 — Copyright (c) 2026 Sixik. SPDX-License-Identifier: LGPL-3.0-or-later
 * widgets/graph/NodeGraph.java
 * Modified by GTNH Flow, 2026-12-24. Java 8 client subset, see META-INF/gtnhflow/ui/NOTICE.txt.
 */
package com.gtnhflow.platform.ui.adapter.unigui;

/** Read-only projection. The host supplies indexed, already arranged nodes, including crossing edges. */
public final class NodeGraph {
    private final Viewport2D viewport = new Viewport2D();
    private float[] wirePoints;

    public NodeGraph(double x, double y, double zoom) {
        viewport.zoomRange(0.125, 2.5).set(x, y, zoom);
    }

    public NodeGraph panBy(double dx, double dy) {
        viewport.panBy(dx, dy);
        return this;
    }

    public NodeGraph zoomTo(double rootX, double rootY, double scale) {
        viewport.zoomTo(rootX, rootY, scale);
        return this;
    }

    public double viewportX() {
        return viewport.x();
    }

    public double viewportY() {
        return viewport.y();
    }

    public double zoom() {
        return viewport.zoom();
    }

    public double worldToRootX(double worldX) {
        return viewport.worldToScreenX(worldX);
    }

    public double worldToRootY(double worldY) {
        return viewport.worldToScreenY(worldY);
    }

    public double rootToWorldX(double rootX) {
        return viewport.screenToWorldX(rootX);
    }

    public double rootToWorldY(double rootY) {
        return viewport.screenToWorldY(rootY);
    }

    public interface Stroke {
        void segment(float x0, float y0, float x1, float y1);
    }

    public void renderConnection(RectView fromItem, RectView toItem, boolean down, Stroke draw) {
        NodeGraphPortSide fromSide = down ? NodeGraphPortSide.BOTTOM : NodeGraphPortSide.RIGHT;
        NodeGraphPortSide toSide = down ? NodeGraphPortSide.TOP : NodeGraphPortSide.LEFT;
        PortPoint from = portPoint(fromItem, fromSide, 0.5f);
        PortPoint to = portPoint(toItem, toSide, 0.5f);
        if (wirePoints == null) wirePoints = new float[NodeGraphWires.BUFFER_SIZE];
        int wireCount = NodeGraphWires.build(from.x, from.y, fromSide, to.x, to.y, toSide,
            (float) zoom(), wirePoints);
        for (int i = 2; i < wireCount * 2; i += 2) {
            draw.segment(wirePoints[i - 2], wirePoints[i - 1], wirePoints[i], wirePoints[i + 1]);
        }
    }

    private static PortPoint portPoint(RectView item, NodeGraphPortSide side, float offset) {
        float width = item.width();
        float height = item.height();
        float x = item.x();
        float y = item.y();
        switch (side) {
            case LEFT: y += height * offset; break;
            case RIGHT:
                x += width;
                y += height * offset;
                break;
            case TOP: x += width * offset; break;
            case BOTTOM:
                x += width * offset;
                y += height;
                break;
        }
        return new PortPoint(x, y);
    }

    private static final class PortPoint {
        final float x, y;
        PortPoint(float x, float y) { this.x = x; this.y = y; }
    }
}
