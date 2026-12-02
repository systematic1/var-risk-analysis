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

    public double calculateHistoricalVaR(
            double[][] historicalReturns,
            double[] positionValues,
            double confidenceLevel,
            int horizonDays) {

        int numDays = historicalReturns.length;
        int numAssets = positionValues.length;
        double[] simulatedPnL = new double[numDays];

        for (int d = 0; d < numDays; d++) {
            double dailyPnL = 0.0;
            for (int a = 0; a < numAssets; a++)
                dailyPnL += historicalReturns[d][a];
            simulatedPnL[d] = dailyPnL;
        }

        Arrays.sort(simulatedPnL);

        // Find the tail percentile index corresponding to (1 - confidenceLevel)
        double alpha = 1.0 - confidenceLevel;
        int index = (int) Math.floor(alpha * numDays);
        index = Math.clamp(index, 0, numDays - 1);

        // VaR is conventionally expressed as a positive loss number
        double oneDayVaR = -simulatedPnL[index];
        return oneDayVaR * Math.sqrt(horizonDays);
    }

    public HistoricalBacktestSimulation generateHistoricalBacktestSimulation(
            INDArray logReturnsMatrix,
            double[] positionValues,
            int rollingWindowDays,
            double confidenceLevel) {

        int totalDays = logReturnsMatrix.rows();
        if (totalDays <= rollingWindowDays) {
            throw new IllegalArgumentException("Total days (" + totalDays +
                    ") must exceed rolling lookback window (" + rollingWindowDays + ")");
        }

        int testDays = totalDays - rollingWindowDays;
        int exceptionCount = 0;
        int consecutiveBreaches = 0;
        int maxConsecutiveBreaches = 0;
        int maxCluster = 0;
        double[][] allReturns = logReturnsMatrix.toDoubleMatrix();

        for (int t = rollingWindowDays; t < totalDays; t++) {
            double[][] windowReturns = Arrays.copyOfRange(allReturns, t - rollingWindowDays, t);
            double forecastedVaR = calculateHistoricalVaR(windowReturns, positionValues, confidenceLevel, 1);

            double realizedPnL = 0.0;
            for (int a = 0; a < positionValues.length; a++)
                realizedPnL += allReturns[t][a];

            if (-realizedPnL > forecastedVaR) {
                exceptionCount++;
                consecutiveBreaches++;
                maxCluster = Math.max(maxCluster, consecutiveBreaches);
                maxConsecutiveBreaches = Math.max(maxConsecutiveBreaches, maxCluster);
            }
            else
                consecutiveBreaches = 0;
        }

        double observedRate = (double)exceptionCount / (double)testDays;
        double expectedRate = 1.0 - confidenceLevel;

        return new HistoricalBacktestSimulation(testDays, exceptionCount, observedRate * 100,
                expectedRate * 100, maxCluster, maxConsecutiveBreaches);
    }
}
