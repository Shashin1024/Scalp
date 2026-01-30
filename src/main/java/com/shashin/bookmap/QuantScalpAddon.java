package com.shashin.bookmap;

import velox.api.layer1.annotations.Layer1ApiVersion;
import velox.api.layer1.annotations.Layer1ApiVersionValue;
import velox.api.layer1.annotations.Layer1SimpleAttachable;
import velox.api.layer1.annotations.Layer1StrategyName;
import velox.api.layer1.data.InstrumentInfo;
import velox.api.layer1.data.TradeInfo;
import velox.api.layer1.simplified.Api;
import velox.api.layer1.simplified.CustomModule;
import velox.api.layer1.simplified.DepthDataListener;
import velox.api.layer1.simplified.InitialState;
import velox.api.layer1.simplified.TradeDataListener;

import javax.swing.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;

@Layer1SimpleAttachable
@Layer1StrategyName("Quant Scalp")
@Layer1ApiVersion(Layer1ApiVersionValue.VERSION2)
public class QuantScalpAddon implements
        CustomModule,
        TradeDataListener,
        DepthDataListener {

    private final QuantEngine engine;
    private DashboardPanel dashboard;
    private JFrame frame;
    private String alias;
    private Api api;
    private Timer uiTimer;

    public QuantScalpAddon() {
        this.engine = new QuantEngine();
    }

    @Override
    public void initialize(String alias, InstrumentInfo instrumentInfo, Api api, InitialState initialState) {
        this.alias = alias;
        this.api = api;

        SwingUtilities.invokeLater(this::showDashboard);

        // UI Repaint Timer
        // We accumulate data on trades, but repaint at 10Hz to save CPU
        uiTimer = new Timer(100, e -> {
            if (dashboard != null) {
                dashboard.repaint();
            }
        });
        uiTimer.start();
    }

    @Override
    public void stop() {
        if (uiTimer != null) {
            uiTimer.stop();
        }
        SwingUtilities.invokeLater(this::hideDashboard);
    }

    private void showDashboard() {
        if (frame == null) {
            frame = new JFrame("Quant Scalp Dashboard (" + alias + ")");
            dashboard = new DashboardPanel();
            frame.add(dashboard);
            frame.setSize(1000, 800);
            frame.setDefaultCloseOperation(JFrame.HIDE_ON_CLOSE);

            frame.addWindowListener(new WindowAdapter() {
                @Override
                public void windowClosing(WindowEvent e) {
                    // controlled by stop()
                }
            });
        }
        frame.setVisible(true);
    }

    private void hideDashboard() {
        if (frame != null) {
            frame.setVisible(false);
            frame.dispose();
            frame = null;
        }
    }

    @Override
    public void onTrade(double price, int size, TradeInfo tradeInfo) {
        // Update Engine (Math)
        engine.updateTrade(price, size, tradeInfo.isBidAggressor, true);

        // Push Data to Dashboard (Event-based history)
        if (dashboard != null) {
            dashboard.onTrade(engine);
        }
    }

    @Override
    public void onDepth(boolean isBid, int price, int size) {
        engine.updateDepth(isBid, price, size);
        // Note: We do NOT push to dashboard on depth.
        // We match Python's logic: visual state only advances on Trade events.
    }
}