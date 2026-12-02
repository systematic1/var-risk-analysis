package com.kelly.varengine.services;

import com.kelly.varengine.models.OHLCVBar;
import com.kelly.varengine.models.PortfolioPosition;
import com.kelly.varengine.records.ConfidenceVaRReportItem;
import com.kelly.varengine.records.HistoricalBacktestSimulation;
import com.kelly.varengine.records.MonteCarloSimulation;

import org.ejml.simple.SimpleMatrix;
import org.nd4j.linalg.api.ndarray.INDArray;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.*;
import java.util.random.RandomGenerator.SplittableGenerator;

@Service
public class SimulationServices {
    private final VarServices varServices;

    public SimulationServices(VarServices varServices) { this.varServices = varServices; }

    public MonteCarloSimulation performMonteCarloSimulation(
            double[] assetWeights, INDArray weightedPctChangeReturns,
            SimpleMatrix choleskyLMatrix, int maxTrialCount, double portfolioValue,
            double variance, int timeHorizonDays) {

        // Calculate the mean values of each asset's historical value
        double[] assetMeans = new double[assetWeights.length];
        double[] assetStdDevs = new double[assetWeights.length];

        for (int index = 0; index < assetWeights.length; index++) {
            var positionReturns = weightedPctChangeReturns.getColumn(index);
            assetMeans[index] = positionReturns.meanNumber().doubleValue();
            assetStdDevs[index] = positionReturns.stdNumber().doubleValue();
        }

        // #Run parallel Monte Carlo trials
        double[] trialPortfolioReturns = new double[maxTrialCount];
        java.util.stream.IntStream.range(0, maxTrialCount).parallel().forEach(index -> {
            trialPortfolioReturns[index] = performSimulationTrial(choleskyLMatrix, assetWeights,
                    assetMeans, assetStdDevs, timeHorizonDays);
        });

        // Sort trial outcomes for percentile extraction (ascending order of returns)
        Arrays.sort(trialPortfolioReturns);

        // Extract Key Percentiles (e.g., 10th, 5th, 1st percentiles)
        double medianOutcomeValue = portfolioValue * (1.0 + trialPortfolioReturns[maxTrialCount / 2]);
        double[] simConfidenceLevels = { 0.90, 0.95, 0.99, 0.999 };

        int[] percentileTier = new int[simConfidenceLevels.length];
        double[] percentileOutcomes = new double[simConfidenceLevels.length];
        double[] shortfallValues = new double[simConfidenceLevels.length];
        double[] maxLoss = new double[simConfidenceLevels.length];

        for (var index = 0; index < simConfidenceLevels.length; index++) {
            percentileTier[index] = (int) (maxTrialCount * (1.0 - simConfidenceLevels[index]));
            int tierValue = percentileTier[index] != 0 ? percentileTier[index] : 1;
            percentileOutcomes[index] = portfolioValue * (1.0 + trialPortfolioReturns[tierValue]);

            // Compute Expected Shortfall (Conditional VaR) at 95% confidence (mean loss beyond 5th percentile)
            double sumTailLosses = 0.0;
            for (int trialIndex = 0; trialIndex < tierValue; trialIndex++)
                sumTailLosses += trialPortfolioReturns[trialIndex];

            sumTailLosses = sumTailLosses * portfolioValue / tierValue;

            shortfallValues[index] = Math.abs(sumTailLosses);
            maxLoss[index] = Math.abs(trialPortfolioReturns[tierValue]);
        }

        var simConfidenceVaRValues = new ConfidenceVaRReportItem[simConfidenceLevels.length];
        java.util.stream.IntStream.range(0, simConfidenceLevels.length).parallel().forEach(level -> {
            double zScoreP = varServices.calculateZScore(simConfidenceLevels[level]);
            double varValueP = varServices.calculateVaRValue(variance, zScoreP);
            String percentileString = varServices.getPercentileString(simConfidenceLevels[level]);

            var simVaRValues = new ConfidenceVaRReportItem(
                    simConfidenceLevels[level],
                    percentileString,
                    percentileOutcomes[level],
                    varValueP,
                    maxLoss[level],
                    shortfallValues[level]
            );
            simConfidenceVaRValues[level] = simVaRValues;
        });

        return new MonteCarloSimulation(maxTrialCount, simConfidenceLevels, assetMeans,
                assetStdDevs, medianOutcomeValue, trialPortfolioReturns, simConfidenceVaRValues);
    }

    public double performSimulationTrial(SimpleMatrix choleskyL, double[] assetWeights, double[] assetMeans,
                                         double[] assetStdDevs, int timeHorizonDays) {
        int numAssets = assetWeights.length;
        SplittableGenerator rand = SplittableGenerator.of("L64X128MixRandom");

        // Generate independent standard normal vector Z (N x 1)
        SimpleMatrix zNormals = new SimpleMatrix(numAssets, 1);
        for (int index = 0; index < numAssets; index++)
            zNormals.set(index, 0, rand.nextGaussian());

        SimpleMatrix correlatedShocks = choleskyL.mult(zNormals);

        double[] portfolioReturn = { 0.0 };
        final double dt = Math.sqrt(timeHorizonDays); // scaling by horizon time steps

        for (int index = 0; index < numAssets; index++) {
            double drift = (assetMeans[index] - 0.5 * Math.pow(assetStdDevs[index], 2)) * timeHorizonDays;
            double shock = correlatedShocks.get(index, 0) * dt;
            double assetReturn = Math.exp(drift + shock) - 1.0;
            portfolioReturn[0] += assetWeights[index] * assetReturn;
        }

        return portfolioReturn[0];
    }

    /* ********** Historical VaR calculation (from Gemini) ************ */

    /**
     * Step 1.3 - 1.5: Calculates Historical Simulation VaR from a lookback window of asset returns.
     *
     * @param historicalReturns 2D array [days][assets] of historical daily returns (e.g., 0.01 for +1%)
     * @param positionValues    1D array [assets] of current dollar exposure per asset
     * @param confidenceLevel   e.g., 0.95 for 95% VaR or 0.99 for 99% VaR
     * @param horizonDays       Holding period in days (1 for 1-day VaR)
     * @return Positive dollar VaR threshold
     */
    public double calculateHistoricalVaR(
            double[][] historicalReturns,
            double[] positionValues,
            double confidenceLevel,
            int horizonDays) {

        int numDays = historicalReturns.length;
        int numAssets = positionValues.length;
        double[] simulatedPnL = new double[numDays];

        // Step 1.3: Simulate hypothetical P&L for each historical day
        for (int d = 0; d < numDays; d++) {
            double dailyPnL = 0.0;
            for (int a = 0; a < numAssets; a++)
                dailyPnL += historicalReturns[d][a] * positionValues[a];
            simulatedPnL[d] = dailyPnL;
        }

        // Step 1.4: Sort P&L from worst loss (most negative) to highest gain
        Arrays.sort(simulatedPnL);

        // Find the tail percentile index corresponding to (1 - confidenceLevel)
        double alpha = 1.0 - confidenceLevel;
        int index = (int) Math.floor(alpha * numDays);
        index = Math.clamp(index, 0, numDays - 1); // Math.max(0, Math.min(index, numDays - 1));

        // VaR is conventionally expressed as a positive loss number
        double oneDayVaR = -simulatedPnL[index];

        // Step 1.5: Scale horizon using the square-root-of-time rule
        return oneDayVaR * Math.sqrt(horizonDays);
    }

    /**
     * Step 2.1 - 2.4: Runs a rolling historical VaR backtest over an out-of-sample period.
     *
     * @param logReturnsMatrix  Full chronological return matrix [totalDays][assets]
     * @param positionValues    Portfolio dollar exposures [assets]
     * @param lookbackWindow    Number of trailing days used to estimate VaR (e.g., 250)
     * @param confidenceLevel   e.g., 0.95 or 0.99
     */
    public HistoricalBacktestSimulation generateHistoricalBacktestSimulation(
            INDArray logReturnsMatrix,
            double[] positionValues,
            int lookbackWindow,
            double confidenceLevel) {

        int totalDays = logReturnsMatrix.rows();
        if (totalDays <= lookbackWindow)
            throw new IllegalArgumentException("Total days (" + totalDays + ") must exceed lookback window (" + lookbackWindow + ")");

        int testDays = totalDays - lookbackWindow;
        int exceptionCount = 0;
        int consecutiveBreaches = 0;
        int maxConsecutiveBreaches = 0;
        int maxCluster = 0;
        double[][] allReturns = logReturnsMatrix.toDoubleMatrix();

        // Step 2.1: Roll the estimation window forward across the test period
        for (int t = lookbackWindow; t < totalDays; t++) {
            double[][] windowReturns = Arrays.copyOfRange(allReturns, t - lookbackWindow, t);
            double forecastedVaR = calculateHistoricalVaR(windowReturns, positionValues, confidenceLevel, 1);

            // Step 2.2: Calculate actual realized P&L on day t
            double realizedPnL = 0.0;
            for (int a = 0; a < positionValues.length; a++)
                realizedPnL += allReturns[t][a] * positionValues[a];

            // Step 2.3: Check if actual loss exceeds forecasted VaR
            double realizedLoss = -realizedPnL;
            boolean isBreach = realizedLoss > forecastedVaR;

            if (isBreach) {
                exceptionCount++;
                consecutiveBreaches++;
                maxCluster = Math.max(maxCluster, consecutiveBreaches);
                maxConsecutiveBreaches = Math.max(maxConsecutiveBreaches, maxCluster);
            }
            else
                consecutiveBreaches = 0;
        }

        // Step 2.4: Evaluate exception frequency and clustering
        double observedRate = (double)exceptionCount / (double)testDays;
        double expectedRate = 1.0 - confidenceLevel;

        /*
        System.out.printf("Test Days: %d%n", testDays);
        System.out.printf("Exceptions (Breaches): %d%n", exceptions);
        System.out.printf("Observed Breach Rate: %.2f%% (Expected: %.2f%%)%n",
                observedRate * 100, expectedRate * 100);
        System.out.printf("Max Consecutive Breaches (Clustering): %d%n", maxCluster);
        */

        return new HistoricalBacktestSimulation(testDays, exceptionCount, observedRate * 100,
                expectedRate * 100, maxCluster, maxConsecutiveBreaches);
    }

    /*
    public static void ___main(String[] args) {
        // Example usage with synthetic return data (300 days, 2 assets)
        int totalDays = 300;
        int lookbackWindow = 250;
        double[] positionValues = {600_000.0, 400_000.0}; // $1M portfolio
        double[][] returns = new double[totalDays][2];

        // It creates random return-data here:
        // * Instead of this, use the percentage-change return data already calculated
        java.util.Random rng = new java.util.Random(42);
        for (int d = 0; d < totalDays; d++) {
            returns[d][0] = rng.nextGaussian() * 0.012; // ~1.2% daily vol
            returns[d][1] = rng.nextGaussian() * 0.008; // ~0.8% daily vol
        }

        runBacktest(returns, positionValues, lookbackWindow, 0.95);
    }
    */
}
