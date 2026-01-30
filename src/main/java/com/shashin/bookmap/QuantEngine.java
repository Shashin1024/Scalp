package com.shashin.bookmap;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.DoubleSummaryStatistics;
import java.util.TreeMap;
import java.util.Collections;
import java.util.Iterator;
import java.util.Map;

public class QuantEngine {
    // --- CONFIGURATION ---
    private static final double VPIN_BUCKET_VOLUME = 100;
    private static final double RA_VPIN_BUCKET_VOLUME = 25;
    private static final int LAMBDA_WINDOW = 50;
    private static final int ZSCORE_WINDOW = 300;
    private static final double LIQ_DECAY = 0.95;

    // MP Settings
    private static final int MP_ROLLING_WINDOW = 3000; // Baseline (Slow)
    private static final int MP_DECAY_WINDOW = 100; // Smoothing (Fast)

    // --- STATE ---

    // 1. OFI
    private double ofiCumulative = 0;
    private final Deque<Double> ofiHistory = new ArrayDeque<>(ZSCORE_WINDOW);
    private double ofiZScore = 0.0;

    // 2. VPIN
    private double bucketVol = 0;
    private double bucketBuy = 0;
    private double bucketSell = 0;
    private double vpin = 0.0;

    // 3. Lambda
    private static class TradeTick {
        double price;
        double signedVol;

        TradeTick(double p, double v) {
            this.price = p;
            this.signedVol = v;
        }
    }

    private final Deque<TradeTick> lambdaWindow = new ArrayDeque<>(LAMBDA_WINDOW);
    private double kyleLambda = 0.0;

    // 4. Sweep Frequency (timestamps in seconds)
    private final Deque<Double> sweepsBuy = new ArrayDeque<>();
    private final Deque<Double> sweepsSell = new ArrayDeque<>();
    private int sweepFreqBuy = 0;
    private int sweepFreqSell = 0;

    // 5. Absorption & BBO Tracking
    private final TreeMap<Double, Double> bidBook = new TreeMap<>(Collections.reverseOrder());
    private final TreeMap<Double, Double> askBook = new TreeMap<>();

    private double lastBidSize = 1; // avoid div/0
    private double lastAskSize = 1;
    private double absorption = 0.0;

    // 6. Micro-Price
    private double bestBid = 0;
    private double bestAsk = 0;

    private double rawMicroDiv = 0.0;
    private double microDiv = 0.0;

    // History of Raw MicroDiv values
    private final Deque<Double> mpHistory = new ArrayDeque<>(MP_ROLLING_WINDOW);

    // 7. Liquidity Impulse
    private double liqBidImpulse = 0.0;
    private double liqAskImpulse = 0.0;

    // 8. New Python Logic (RA-VPIN, ATS, ATR, Composite)
    private double raVpin = 0.5; // Starts at 0.5
    private double raBucketVol = 0;
    private double raBucketBuy = 0;
    private double raBucketSell = 0;

    // Toxic Volume Tracking
    private double vpinToxicVol = 0;
    private double vpinToxicBuy = 0;
    private double vpinToxicSell = 0;

    private double raVpinToxicVol = 0;
    private double raVpinToxicBuy = 0;
    private double raVpinToxicSell = 0;

    // Toxic Volume Tracking - ACCUMULATORS (Internal)
    private double vpinToxicVolAccum = 0;
    private double vpinToxicBuyAccum = 0;
    private double vpinToxicSellAccum = 0;

    private double raVpinToxicVolAccum = 0;
    private double raVpinToxicBuyAccum = 0;
    private double raVpinToxicSellAccum = 0;

    private long lastToxicTimeVpin = 0;
    private long lastToxicTimeRaVpin = 0;

    // Time Metrics State
    private boolean isVpinToxic = false;
    private long vpinToxicStartTime = 0;
    private long vpinToxicEndTime = 0;

    private boolean isRaVpinToxic = false;
    private long raVpinToxicStartTime = 0;
    private long raVpinToxicEndTime = 0;

    private double ats = 1.0;
    private double atr = 1.0;
    private double compositeScore = 0.0;

    // ATS State
    private final Deque<Double> tradeSizes = new ArrayDeque<>(LAMBDA_WINDOW); // Reusing window size 50

    // ATR State
    private int currentRunDir = 0; // 1 for Bid/Buy, -1 for Ask/Sell
    private int currentRunLength = 0;
    private final Deque<Integer> runLengths = new ArrayDeque<>(LAMBDA_WINDOW);

    public QuantEngine() {
    }

    public void updateDepth(boolean isBid, double price, double size) {
        // 1. Update the Book State
        Map<Double, Double> book = isBid ? bidBook : askBook;
        if (size <= 0) {
            book.remove(price);
        } else {
            book.put(price, size);
        }

        // 2. Determine new BBO from Book
        double newBestPrice = 0;
        double newBestSize = 0;

        if (!book.isEmpty()) {
            Double top = ((TreeMap<Double, Double>) book).firstKey();
            if (top != null) {
                newBestPrice = top;
                Double s = book.get(top);
                newBestSize = (s != null) ? s : 0;
            }
        }

        // 3. Calculate Impulse
        if (isBid) {
            if (newBestPrice > 0) {
                if (newBestPrice > bestBid) {
                    liqBidImpulse += newBestSize;
                } else if (newBestPrice == bestBid) {
                    double delta = newBestSize - lastBidSize;
                    liqBidImpulse += delta;
                }
            }
            bestBid = newBestPrice;
            lastBidSize = newBestSize;

        } else {
            if (newBestPrice > 0) {
                if (bestAsk == 0 || newBestPrice < bestAsk) {
                    liqAskImpulse += newBestSize;
                } else if (newBestPrice == bestAsk) {
                    double delta = newBestSize - lastAskSize;
                    liqAskImpulse += delta;
                }
            }
            bestAsk = newBestPrice;
            lastAskSize = newBestSize;
        }

        // 4. Micro-Price Calc
        if (bestBid > 0 && bestAsk > 0 && (lastBidSize + lastAskSize) > 0) {
            double mp = (lastBidSize * bestAsk + lastAskSize * bestBid) / (lastBidSize + lastAskSize);
            double mid = (bestAsk + bestBid) / 2.0;
            // Store RAW deviation
            rawMicroDiv = (mid - mp) * 10000;
        }
    }

    /**
     * Updates trade stats and performs the "export" logic
     */
    public void updateTrade(double price, double size, boolean isBid, boolean isAggressor) {
        double signedVol = isBid ? size : -size;

        // 1. OFI
        ofiCumulative += signedVol;

        // OFI Z-Score
        if (ofiHistory.size() >= ZSCORE_WINDOW) {
            ofiHistory.pollFirst();
        }
        ofiHistory.addLast(signedVol);

        if (ofiHistory.size() >= 2) {
            DoubleSummaryStatistics stats = ofiHistory.stream().mapToDouble(Double::doubleValue).summaryStatistics();
            double mean = stats.getAverage();
            double sumSqDiff = 0;
            for (double val : ofiHistory) {
                sumSqDiff += Math.pow(val - mean, 2);
            }
            double std = Math.sqrt(sumSqDiff / (ofiHistory.size() - 1));
            ofiZScore = (std > 0) ? (signedVol - mean) / std : 0;
        }

        // 2. VPIN
        bucketVol += size;
        if (isBid)
            bucketBuy += size;
        else
            bucketSell += size;

        if (bucketVol >= VPIN_BUCKET_VOLUME) {
            vpin = Math.abs(bucketBuy - bucketSell) / bucketVol;
            bucketVol = 0;
            bucketBuy = 0;
            bucketSell = 0;
        }

        // Toxic Volume Logic (Standard VPIN)
        if (vpin > 0.7) {
            long now = System.currentTimeMillis();

            if (!isVpinToxic) {
                // START of new toxic event
                isVpinToxic = true;
                vpinToxicStartTime = now;

                // RESET Accumulators immediately for new event
                vpinToxicVolAccum = 0;
                vpinToxicBuyAccum = 0;
                vpinToxicSellAccum = 0;
            }

            // Accumulate
            vpinToxicVolAccum += size;
            if (isBid) {
                vpinToxicBuyAccum += size;
            } else {
                vpinToxicSellAccum += size;
            }

            // Update Display Variables to match Accumulator (Live update)
            vpinToxicVol = vpinToxicVolAccum;
            vpinToxicBuy = vpinToxicBuyAccum;
            vpinToxicSell = vpinToxicSellAccum;

            lastToxicTimeVpin = now; // Update timestamp

        } else {
            // VPIN <= 0.7
            long now = System.currentTimeMillis();

            if (isVpinToxic) {
                // END of toxic event
                isVpinToxic = false;
                vpinToxicEndTime = now;

                // RESET Accumulators immediately
                vpinToxicVolAccum = 0;
                vpinToxicBuyAccum = 0;
                vpinToxicSellAccum = 0;

                // Display variables remain holding the FINAL value of the event
            }

            // Check if we need to clear the Display variables (5 minute persistence from
            // last activity)
            if (now - lastToxicTimeVpin > 5 * 60 * 1000) {
                vpinToxicVol = 0;
                vpinToxicBuy = 0;
                vpinToxicSell = 0;
            }
        }

        // RA-VPIN (Separate Bucket)
        raBucketVol += size;
        if (isBid)
            raBucketBuy += size;
        else
            raBucketSell += size;

        if (raBucketVol >= RA_VPIN_BUCKET_VOLUME) {
            // New RA-VPIN Calculation
            // RA-VPIN formula: |Buy - Sell| / Total
            double rawRaVpin = Math.abs(raBucketBuy - raBucketSell) / raBucketVol;
            // Smooth it slightly: current_vpin = (current_vpin * 0.7) + (raw_vpin * 0.3)
            raVpin = (raVpin * 0.7) + (rawRaVpin * 0.3);

            raBucketVol = 0;
            raBucketBuy = 0;
            raBucketSell = 0;
        }

        // Toxic Volume Logic (RA-VPIN)
        if (raVpin > 0.7) {
            long now = System.currentTimeMillis();

            if (!isRaVpinToxic) {
                // START of new toxic event
                isRaVpinToxic = true;
                raVpinToxicStartTime = now;

                // RESET Accumulators immediately
                raVpinToxicVolAccum = 0;
                raVpinToxicBuyAccum = 0;
                raVpinToxicSellAccum = 0;
            }

            // Accumulate
            raVpinToxicVolAccum += size;
            if (isBid) {
                raVpinToxicBuyAccum += size;
            } else {
                raVpinToxicSellAccum += size;
            }

            // Update Display Variables to match Accumulator (Live update)
            raVpinToxicVol = raVpinToxicVolAccum;
            raVpinToxicBuy = raVpinToxicBuyAccum;
            raVpinToxicSell = raVpinToxicSellAccum;

            lastToxicTimeRaVpin = now; // Update timestamp

        } else {
            // RA-VPIN <= 0.7
            long now = System.currentTimeMillis();

            if (isRaVpinToxic) {
                // END of toxic event
                isRaVpinToxic = false;
                raVpinToxicEndTime = now;

                // RESET Accumulators immediately
                raVpinToxicVolAccum = 0;
                raVpinToxicBuyAccum = 0;
                raVpinToxicSellAccum = 0;

                // Display variables remain holding the FINAL value of the event
            }

            // Check if we need to clear the Display variables (5 minute persistence)
            if (now - lastToxicTimeRaVpin > 5 * 60 * 1000) {
                raVpinToxicVol = 0;
                raVpinToxicBuy = 0;
                raVpinToxicSell = 0;
            }
        }

        // 3. Lambda
        if (lambdaWindow.size() >= LAMBDA_WINDOW) {
            lambdaWindow.pollFirst();
        }
        lambdaWindow.addLast(new TradeTick(price, signedVol));

        if (lambdaWindow.size() > 10) {
            double firstPrice = lambdaWindow.peekFirst().price;
            double lastPrice = lambdaWindow.peekLast().price;
            double dp = lastPrice - firstPrice;
            double dv = lambdaWindow.stream().mapToDouble(t -> t.signedVol).sum();

            kyleLambda = (dv != 0) ? (dp / dv) * 10000 : 0;
        }

        // 4. Sweeps
        double now = System.currentTimeMillis() / 1000.0;
        Deque<Double> activeDeque = isBid ? sweepsBuy : sweepsSell;

        activeDeque.addLast(now);
        while (!activeDeque.isEmpty() && (now - activeDeque.peekFirst() > 10.0)) {
            activeDeque.pollFirst();
        }

        if (isBid)
            sweepFreqBuy = activeDeque.size();
        else
            sweepFreqSell = activeDeque.size();

        // 5. Absorption
        double visible = isBid ? lastAskSize : lastBidSize;
        absorption = (visible > 0) ? size / visible : 0;

        // 6. ATS (Average Trade Size)
        // Window size 50 (same as Python WINDOW_SIZE)
        if (tradeSizes.size() >= LAMBDA_WINDOW) {
            tradeSizes.pollFirst();
        }
        tradeSizes.addLast(size);

        if (!tradeSizes.isEmpty()) {
            double sumStats = 0;
            for (Double d : tradeSizes)
                sumStats += d;
            ats = sumStats / tradeSizes.size();
        }

        // 7. ATR (Average Trade Run)
        int tradeDir = isBid ? 1 : -1;
        if (tradeDir == currentRunDir) {
            currentRunLength++;
        } else {
            // Run ended
            if (currentRunLength > 0) {
                if (runLengths.size() >= LAMBDA_WINDOW) {
                    runLengths.pollFirst();
                }
                runLengths.addLast(currentRunLength);
            }
            // Reset run
            currentRunDir = tradeDir;
            currentRunLength = 1;
        }

        if (!runLengths.isEmpty()) {
            double sumRuns = 0;
            for (Integer i : runLengths)
                sumRuns += i;
            atr = sumRuns / runLengths.size();
        }

        // 8. Composite Score
        calculateCompositeScore();

        // --- DECAY / CENTER IMPULSE & MP ---
        performDecay();
    }

    private void performDecay() {
        // Impulse Decay
        liqBidImpulse *= LIQ_DECAY;
        liqAskImpulse *= LIQ_DECAY;

        if (Math.abs(liqBidImpulse) < 0.1)
            liqBidImpulse = 0;
        if (Math.abs(liqAskImpulse) < 0.1)
            liqAskImpulse = 0;

        // MP Rolling Window Logic (Smoothed Centering)
        if (mpHistory.size() >= MP_ROLLING_WINDOW) {
            mpHistory.pollFirst();
        }
        mpHistory.addLast(rawMicroDiv);

        // Compute Averages
        // 1. Slow Baseline (Mean of all 3000)
        double totalSum = 0;
        for (Double val : mpHistory) {
            totalSum += val;
        }
        double slowAvg = (mpHistory.isEmpty()) ? 0 : totalSum / mpHistory.size();

        // 2. Fast Signal (Mean of last 100/DECAY_WINDOW)
        double fastSum = 0;
        int count = 0;
        // Use descending iterator to get most recent
        Iterator<Double> it = mpHistory.descendingIterator();
        while (it.hasNext() && count < MP_DECAY_WINDOW) {
            fastSum += it.next();
            count++;
        }
        double fastAvg = (count > 0) ? fastSum / count : 0;

        // Metric = Fast Smoothed - Slow Baseline
        // This removes drift (centers to 0) AND filters high-frequency noise
        microDiv = fastAvg - slowAvg;
    }

    private void calculateCompositeScore() {
        // We define "Informed Toxicity" as:
        // 1. High VPIN (Imbalance)
        // 2. High ATR (Clustering/Sweeping)
        // 3. Low ATS (Slicing/Iceberging) - Inverse relationship

        double score = 0.0;

        // 1. VPIN Contribution (Base signal)
        if (raVpin > 0.65) {
            score += 0.4;
        }

        // 2. ATR Contribution (Confirmation)
        if (atr > 2.0) {
            score += 0.3;
        }

        // 3. ATS Contribution (Context)
        if (ats < 10) {
            score += 0.3;
        }

        compositeScore = Math.min(score, 1.0);
    }

    // --- GETTERS ---
    public double getOfiCumulative() {
        return ofiCumulative;
    }

    public double getOfiZScore() {
        return ofiZScore;
    }

    public double getVpin() {
        return vpin;
    }

    public double getKyleLambda() {
        return kyleLambda;
    }

    public int getSweepFreqBuy() {
        return sweepFreqBuy;
    }

    public int getSweepFreqSell() {
        return sweepFreqSell;
    }

    public double getAbsorption() {
        return absorption;
    }

    public double getMicroDiv() {
        return microDiv;
    }

    public double getLiqBidImpulse() {
        return liqBidImpulse;
    }

    public double getLiqAskImpulse() {
        return liqAskImpulse;
    }

    public double getRaVpin() {
        return raVpin;
    }

    public double getAts() {
        return ats;
    }

    public double getAtr() {
        return atr;
    }

    public double getCompositeScore() {
        return compositeScore;
    }

    public double getVpinToxicVol() {
        return vpinToxicVol;
    }

    public double getVpinToxicBuy() {
        return vpinToxicBuy;
    }

    public double getVpinToxicSell() {
        return vpinToxicSell;
    }

    public double getRaVpinToxicVol() {
        return raVpinToxicVol;
    }

    public double getRaVpinToxicBuy() {
        return raVpinToxicBuy;
    }

    public double getRaVpinToxicSell() {
        return raVpinToxicSell;
    }

    public long getLastToxicTimeVpin() {
        return lastToxicTimeVpin;
    }

    public long getLastToxicTimeRaVpin() {
        return lastToxicTimeRaVpin;
    }

    public boolean isVpinToxic() {
        return isVpinToxic;
    }

    public long getVpinToxicStartTime() {
        return vpinToxicStartTime;
    }

    public long getVpinToxicEndTime() {
        return vpinToxicEndTime;
    }

    public boolean isRaVpinToxic() {
        return isRaVpinToxic;
    }

    public long getRaVpinToxicStartTime() {
        return raVpinToxicStartTime;
    }

    public long getRaVpinToxicEndTime() {
        return raVpinToxicEndTime;
    }
}
