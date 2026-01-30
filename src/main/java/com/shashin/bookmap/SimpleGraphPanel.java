package com.shashin.bookmap;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

public class SimpleGraphPanel extends JPanel {
    private final String title;
    private final List<Double> data = new ArrayList<>();
    private final List<Double> data2 = new ArrayList<>(); // Optional second series
    private final int maxHistory;
    private Color color1 = Color.CYAN;
    private Color color2 = Color.RED;
    private boolean centerZero = false;
    private Double fixedMin = null;
    private Double fixedMax = null;

    // Overlay
    private String overlayText = null;

    // Barriers
    private static class Barrier {
        double value;
        Color color;

        Barrier(double v, Color c) {
            value = v;
            color = c;
        }
    }

    private final List<Barrier> barriers = new ArrayList<>();

    // Font settings
    private final Font titleFont = new Font("SansSerif", Font.BOLD, 12);
    private final Font labelFont = new Font("SansSerif", Font.PLAIN, 10);

    public SimpleGraphPanel(String title, int maxHistory) {
        this.title = title;
        this.maxHistory = maxHistory;
        setBackground(Color.BLACK);
    }

    public void setColor(Color c) {
        this.color1 = c;
    }

    public void setColors(Color c1, Color c2) {
        this.color1 = c1;
        this.color2 = c2;
    }

    public void setCenterZero(boolean b) {
        this.centerZero = b;
    }

    public void setFixedYRange(double min, double max) {
        this.fixedMin = min;
        this.fixedMax = max;
    }

    public void addConstantLine(double value, Color color) {
        this.barriers.add(new Barrier(value, color));
    }

    public void setOverlayText(String text) {
        this.overlayText = text;
        repaint();
    }

    public void addValue(double val) {
        synchronized (data) {
            data.add(val);
            if (data.size() > maxHistory)
                data.remove(0);
        }
    }

    public void addValues(double v1, double v2) {
        synchronized (data) {
            data.add(v1);
            if (data.size() > maxHistory)
                data.remove(0);
            data2.add(v2);
            if (data2.size() > maxHistory)
                data2.remove(0);
        }
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        Graphics2D g2 = (Graphics2D) g;
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        int w = getWidth();
        int h = getHeight();

        // Margins for labels
        int marginTop = 40;
        int marginBottom = 20;
        int marginLeft = 40;
        int marginRight = 10;

        // Draw Title
        g2.setFont(titleFont);
        g2.setColor(Color.WHITE);
        g2.drawString(title, 10, 15);

        // Draw Overlay Text
        if (overlayText != null) {
            g2.setColor(Color.YELLOW);
            g2.setFont(new Font("SansSerif", Font.BOLD, 14));
            g2.drawString(overlayText, 10, 35);
        }

        // Prepare Data
        List<Double> plotData, plotData2;
        synchronized (data) {
            plotData = new ArrayList<>(data);
            plotData2 = new ArrayList<>(data2);
        }

        // Determine Min/Max
        double min = Double.MAX_VALUE;
        double max = -Double.MAX_VALUE;

        if (fixedMin != null && fixedMax != null) {
            min = fixedMin;
            max = fixedMax;
        } else if (plotData.isEmpty() && plotData2.isEmpty()) {
            min = 0;
            max = 1;
        } else {
            for (double v : plotData) {
                min = Math.min(min, v);
                max = Math.max(max, v);
            }
            for (double v : plotData2) {
                min = Math.min(min, v);
                max = Math.max(max, v);
            }

            if (centerZero) {
                double absMax = Math.max(Math.abs(min), Math.abs(max));
                min = -absMax;
                max = absMax;
            }

            if (Math.abs(max - min) < 1e-9) {
                max += 1.0;
                min -= 1.0;
            }
        }

        // Calculate Nice Scale
        NiceScale yNice = new NiceScale(min, max);
        min = yNice.getNiceMin();
        max = yNice.getNiceMax();
        double tickSpacing = yNice.getTickSpacing();

        // Screen coordinates
        int graphX = marginLeft;
        int graphY = marginTop;
        int graphW = w - marginLeft - marginRight;
        int graphH = h - marginTop - marginBottom;

        // Draw Background Grid logic
        g2.setColor(new Color(40, 40, 40));
        g2.fillRect(graphX, graphY, graphW, graphH);
        g2.setColor(new Color(100, 100, 100)); // Border
        g2.drawRect(graphX, graphY, graphW, graphH);

        // Grid Lines & Y Labels
        g2.setFont(labelFont);
        g2.setColor(Color.GRAY);

        for (double y = Math.ceil(min / tickSpacing) * tickSpacing; y <= max; y += tickSpacing) {
            if (y < min || y > max)
                continue; // floating point tolerance might be needed but simple check for now

            int py = (int) (graphY + graphH - (y - min) / (max - min) * graphH);

            // Horizontal Grid
            g2.setColor(new Color(60, 60, 60));
            g2.drawLine(graphX, py, graphX + graphW, py);

            // Label
            g2.setColor(Color.LIGHT_GRAY);
            String lbl = formatNumber(y);
            FontMetrics fm = g2.getFontMetrics();
            int strW = fm.stringWidth(lbl);
            g2.drawString(lbl, graphX - strW - 4, py + fm.getAscent() / 2 - 2);
        }

        // Zero Line
        if (min <= 0 && max >= 0) {
            int py0 = (int) (graphY + graphH - (0 - min) / (max - min) * graphH);
            g2.setColor(new Color(100, 100, 100));
            g2.drawLine(graphX, py0, graphX + graphW, py0);
        }

        // Draw Barriers
        for (Barrier b : barriers) {
            if (b.value >= min && b.value <= max) {
                int py = (int) (graphY + graphH - (b.value - min) / (max - min) * graphH);
                g2.setColor(b.color);
                Stroke old = g2.getStroke();
                g2.setStroke(new BasicStroke(1.0f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10.0f,
                        new float[] { 5.0f }, 0.0f)); // Dashed
                g2.drawLine(graphX, py, graphX + graphW, py);
                g2.setStroke(old);
            }
        }

        // X Axis Grid & Labels (History)
        double stepX = (double) graphW / maxHistory;
        int xGridInterval = 50; // Draw grid every 50 ticks

        for (int i = 0; i <= maxHistory; i += xGridInterval) {
            int px = (int) (graphX + i * stepX);

            g2.setColor(new Color(60, 60, 60));
            g2.drawLine(px, graphY, px, graphY + graphH);

            g2.setColor(Color.LIGHT_GRAY);
            String lbl = String.valueOf(i);
            FontMetrics fm = g2.getFontMetrics();
            g2.drawString(lbl, px - fm.stringWidth(lbl) / 2, graphY + graphH + fm.getAscent() + 2);
        }

        // Draw Data
        double scaleY = (double) graphH / (max - min);

        drawSeries(g2, plotData, min, max, scaleY, stepX, graphX, graphY + graphH, color1);
        if (!plotData2.isEmpty()) {
            drawSeries(g2, plotData2, min, max, scaleY, stepX, graphX, graphY + graphH, color2);
        }
    }

    private void drawSeries(Graphics2D g2, List<Double> list, double min, double max, double scaleY, double stepX,
            int x0, double yBottom, Color c) {
        if (list.size() < 2)
            return;

        g2.setColor(c);
        g2.setStroke(new BasicStroke(1.5f)); // Slightly thicker line

        for (int i = 1; i < list.size(); i++) {
            double v1 = list.get(i - 1);
            double v2 = list.get(i);

            // Basic clamp for infinite/NaN protection (though list usually has valid
            // doubles)
            if (!Double.isFinite(v1))
                v1 = min;
            if (!Double.isFinite(v2))
                v2 = min;

            // Clamp to view
            double c1 = Math.max(min, Math.min(max, v1));
            double c2 = Math.max(min, Math.min(max, v2));

            int x1 = (int) (x0 + (i - 1) * stepX);
            int y1 = (int) (yBottom - (c1 - min) * scaleY);
            int x2 = (int) (x0 + i * stepX);
            int y2 = (int) (yBottom - (c2 - min) * scaleY);

            g2.drawLine(x1, y1, x2, y2);
        }
    }

    private String formatNumber(double d) {
        if (Math.abs(d) >= 1000)
            return String.format("%.1fk", d / 1000);
        if (Math.abs(d - (int) d) < 1e-4)
            return String.format("%d", (int) d); // Integer
        return String.format("%.2f", d);
    }

    // Nice Scale Helper Class
    private static class NiceScale {
        private double minPoint;
        private double maxPoint;
        private double tickSpacing;
        private double niceMin;
        private double niceMax;

        public NiceScale(double min, double max) {
            this.minPoint = min;
            this.maxPoint = max;
            calculate();
        }

        private void calculate() {
            double range = niceNum(maxPoint - minPoint, false);
            tickSpacing = niceNum(range / 4.0, true); // approx 4 ticks
            niceMin = Math.floor(minPoint / tickSpacing) * tickSpacing;
            niceMax = Math.ceil(maxPoint / tickSpacing) * tickSpacing;
        }

        private double niceNum(double range, boolean round) {
            double exponent;
            double fraction;
            double niceFraction;

            exponent = Math.floor(Math.log10(range));
            fraction = range / Math.pow(10, exponent);

            if (round) {
                if (fraction < 1.5)
                    niceFraction = 1;
                else if (fraction < 3)
                    niceFraction = 2;
                else if (fraction < 7)
                    niceFraction = 5;
                else
                    niceFraction = 10;
            } else {
                if (fraction <= 1)
                    niceFraction = 1;
                else if (fraction <= 2)
                    niceFraction = 2;
                else if (fraction <= 5)
                    niceFraction = 5;
                else
                    niceFraction = 10;
            }

            return niceFraction * Math.pow(10, exponent);
        }

        public double getNiceMin() {
            return niceMin;
        }

        public double getNiceMax() {
            return niceMax;
        }

        public double getTickSpacing() {
            return tickSpacing;
        }
    }
}
