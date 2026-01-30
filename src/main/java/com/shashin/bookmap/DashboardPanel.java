package com.shashin.bookmap;

import javax.swing.*;
import java.awt.*;
import javax.sound.sampled.*;
import java.io.IOException;
import java.net.URL;

public class DashboardPanel extends JPanel {
    private final SimpleGraphPanel pOfi;
    private final SimpleGraphPanel pZScore;
    private final SimpleGraphPanel pVpin;
    private final SimpleGraphPanel pAbsorption;
    private final SimpleGraphPanel pLambda;
    private final SimpleGraphPanel pMicro;
    private final SimpleGraphPanel pSweeps;
    private final SimpleGraphPanel pImpulse;

    // New Panels
    private final SimpleGraphPanel pRaVpin;
    private final SimpleGraphPanel pAts;
    private final SimpleGraphPanel pAtr;
    private final SimpleGraphPanel pComposite;

    private long lastAlertTime = 0;

    public DashboardPanel() {
        setLayout(new GridLayout(6, 2, 2, 2));
        setBackground(Color.DARK_GRAY);

        int history = 300;

        // --- ORDERING BASED ON REQUEST ---
        // 1. RA-VPIN (Imbalance)
        pRaVpin = new SimpleGraphPanel("1. RA-VPIN (Imbalance) > 0.7 = Warning", history);
        pRaVpin.setColor(Color.CYAN);
        pRaVpin.setFixedYRange(0, 1.0);
        pRaVpin.addConstantLine(0.7, Color.RED);
        add(pRaVpin);

        // 2. ATS (Average Trade Size)
        pAts = new SimpleGraphPanel("2. Avg Trade Size (ATS)", history);
        pAts.setColor(Color.YELLOW);
        add(pAts);

        // 3. ATR (Average Trade Run)
        pAtr = new SimpleGraphPanel("3. Avg Trade Run (ATR)", history);
        pAtr.setColor(Color.MAGENTA);
        add(pAtr);

        // 4. Composite Score
        pComposite = new SimpleGraphPanel("4. COMPOSITE TOXICITY SCORE", history);
        pComposite.setColor(Color.GREEN);
        pComposite.setFixedYRange(0, 1.0);
        pComposite.addConstantLine(0.5, Color.GRAY);
        add(pComposite);

        // --- EXISTING CHARTS ---

        // 5. OFI (Cumulative)
        pOfi = new SimpleGraphPanel("5. OFI (Cumulative)", history);
        pOfi.setColor(Color.CYAN);
        add(pOfi);

        // 6. OFI Z-Score
        pZScore = new SimpleGraphPanel("6. OFI Z-Score", history);
        pZScore.setColor(Color.YELLOW);
        pZScore.setFixedYRange(-3, 3);
        pZScore.addConstantLine(2.0, Color.RED);
        pZScore.addConstantLine(-2.0, Color.RED);
        add(pZScore);

        // 7. VPIN (Original)
        pVpin = new SimpleGraphPanel("7. VPIN (Original)", history);
        pVpin.setColor(Color.MAGENTA);
        pVpin.setFixedYRange(0, 1.0);
        add(pVpin);

        // 8. Absorption
        pAbsorption = new SimpleGraphPanel("8. Absorption", history);
        pAbsorption.setColor(Color.ORANGE);
        add(pAbsorption);

        // 9. Kyle's Lambda
        pLambda = new SimpleGraphPanel("9. Kyle's Lambda", history);
        pLambda.setColor(Color.GREEN);
        add(pLambda);

        // 10. Micro-Price
        pMicro = new SimpleGraphPanel("10. MP Div (bp)", history);
        pMicro.setColor(Color.WHITE);
        add(pMicro);

        // 11. Sweep Freq
        pSweeps = new SimpleGraphPanel("11. Sweep Freq", history);
        pSweeps.setColors(Color.GREEN, Color.RED); // Buy/Sell
        add(pSweeps);

        // 12. Impulse
        pImpulse = new SimpleGraphPanel("12. Liq Impulse", history);
        pImpulse.setColors(Color.GREEN, Color.RED);
        pImpulse.setCenterZero(true);
        add(pImpulse);
    }

    /**
     * Push new data point from engine to graphs.
     * Should be called on every Trade event.
     */
    public void onTrade(QuantEngine engine) {
        // We push data to the synchronized lists in SimpleGraphPanel
        // Since this might be called from Bookmap thread, it's fine as addValue is
        // synchronized.
        pOfi.addValue(engine.getOfiCumulative());
        pZScore.addValue(engine.getOfiZScore());
        pVpin.addValue(engine.getVpin());
        pAbsorption.addValue(engine.getAbsorption());
        pLambda.addValue(engine.getKyleLambda());
        pMicro.addValue(engine.getMicroDiv());
        pSweeps.addValues(engine.getSweepFreqBuy(), engine.getSweepFreqSell());
        pImpulse.addValues(engine.getLiqBidImpulse(), engine.getLiqAskImpulse());

        // New Charts
        pRaVpin.addValue(engine.getRaVpin());
        pAts.addValue(engine.getAts());
        pAtr.addValue(engine.getAtr());
        pComposite.addValue(engine.getCompositeScore());

        long now = System.currentTimeMillis();

        // VPIN Overlay
        if (now - engine.getLastToxicTimeVpin() <= 5 * 60 * 1000 && engine.getVpinToxicVol() > 0) {
            String timeStr = "";
            if (engine.isVpinToxic()) {
                long durationSec = (now - engine.getVpinToxicStartTime()) / 1000;
                if (durationSec < 60)
                    timeStr = String.format(" | Dur: %ds", durationSec);
                else
                    timeStr = String.format(" | Dur: %dm", durationSec / 60);
            } else {
                long durationSec = (engine.getVpinToxicEndTime() - engine.getVpinToxicStartTime()) / 1000;
                String durStr = (durationSec < 60) ? String.format("%ds", durationSec)
                        : String.format("%dm", durationSec / 60);

                long sinceSec = (now - engine.getVpinToxicEndTime()) / 1000;
                String sinceStr = (sinceSec < 60) ? String.format("%ds", sinceSec)
                        : String.format("%dm", sinceSec / 60);

                timeStr = String.format(" | Dur: %s | Since: %s", durStr, sinceStr);
            }

            String text = String.format("Buy: %.0f | Sell: %.0f | Delta: %.0f%s",
                    engine.getVpinToxicBuy(),
                    engine.getVpinToxicSell(),
                    engine.getVpinToxicBuy() - engine.getVpinToxicSell(),
                    timeStr);
            pVpin.setOverlayText(text);
        } else {
            pVpin.setOverlayText(null);
        }

        // RA-VPIN Overlay
        if (now - engine.getLastToxicTimeRaVpin() <= 5 * 60 * 1000 && engine.getRaVpinToxicVol() > 0) {
            String timeStr = "";
            if (engine.isRaVpinToxic()) {
                long durationSec = (now - engine.getRaVpinToxicStartTime()) / 1000;
                if (durationSec < 60)
                    timeStr = String.format(" | Dur: %ds", durationSec);
                else
                    timeStr = String.format(" | Dur: %dm", durationSec / 60);
            } else {
                long durationSec = (engine.getRaVpinToxicEndTime() - engine.getRaVpinToxicStartTime()) / 1000;
                String durStr = (durationSec < 60) ? String.format("%ds", durationSec)
                        : String.format("%dm", durationSec / 60);

                long sinceSec = (now - engine.getRaVpinToxicEndTime()) / 1000;
                String sinceStr = (sinceSec < 60) ? String.format("%ds", sinceSec)
                        : String.format("%dm", sinceSec / 60);

                timeStr = String.format(" | Dur: %s | Since: %s", durStr, sinceStr);
            }

            String text = String.format("Buy: %.0f | Sell: %.0f | Delta: %.0f%s",
                    engine.getRaVpinToxicBuy(),
                    engine.getRaVpinToxicSell(),
                    engine.getRaVpinToxicBuy() - engine.getRaVpinToxicSell(),
                    timeStr);
            pRaVpin.setOverlayText(text);
        } else {
            pRaVpin.setOverlayText(null);
        }

        checkAlerts(engine);
    }

    private void checkAlerts(QuantEngine engine) {
        if (engine.getVpin() > 0.7) {
            long now = System.currentTimeMillis();
            // Alert max once every 5 seconds
            if (now - lastAlertTime > 5000) {
                lastAlertTime = now;

                double delta = engine.getVpinToxicBuy() - engine.getVpinToxicSell();
                if (delta >= -100 && delta <= 100) {
                    playSound("alert.wav");
                } else {
                    playSound("whoosh.mp3");
                }
            }
        }
    }

    private void playSound(String resourceName) {
        try {
            URL url = getClass().getClassLoader().getResource(resourceName);
            if (url == null) {
                // System.err.println("Sound file not found: " + resourceName);
                return; // Silent fail if file missing
            }
            AudioInputStream audioIn = AudioSystem.getAudioInputStream(url);
            Clip clip = AudioSystem.getClip();
            clip.open(audioIn);
            clip.start();
        } catch (UnsupportedAudioFileException | IOException | LineUnavailableException e) {
            e.printStackTrace();
        }
    }
}
