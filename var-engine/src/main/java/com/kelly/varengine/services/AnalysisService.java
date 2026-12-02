package com.kelly.varengine.services;

import com.kelly.varengine.models.OHLCVBar;
import com.kelly.varengine.models.PortfolioPosition;
import com.kelly.varengine.records.AnalysisResponse;
import com.kelly.varengine.records.AnalysisSettings;
import com.kelly.varengine.records.ParametricMethod;
import com.kelly.varengine.records.PortfolioData;

import org.springframework.stereotype.Service;
import java.io.IOException;
import java.io.InvalidObjectException;
import java.net.URISyntaxException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class AnalysisService {
    private final MatrixServices matrixServices;
    private final VarServices varServices;
    private final DataLoaderService dataLoaderService;
    private final SimulationServices simulationServices;
    private AnalysisSettings settings;

    public AnalysisService(MatrixServices matrixServices, VarServices varServices,
                           DataLoaderService dataLoaderService, SimulationServices simulationServices) {
        this.matrixServices = matrixServices;
        this.varServices = varServices;
        this.dataLoaderService = dataLoaderService;
        this.simulationServices = simulationServices;
    }

    public void setSettings(AnalysisSettings settings) {
        this.settings = settings;
    }

    public AnalysisResponse RunAnalysis(List<PortfolioPosition> positions)
            throws URISyntaxException, IOException, InterruptedException {
        if (settings == null)
            throw new InvalidObjectException("Analysis settings must be set with setSettings()");

        int points = 0;
        Map<PortfolioPosition, Map<LocalDate, OHLCVBar>> portfolioHistoryData = new LinkedHashMap<>();

        // Loads historical backtest data via Massive
        for (var positionItem : positions) {
            LocalDate startDate = LocalDate.now();
            if (startDate.getDayOfWeek() == DayOfWeek.SATURDAY)
                startDate = startDate.minusDays(1);
            else if (startDate.getDayOfWeek() == DayOfWeek.SUNDAY)
                startDate = startDate.minusDays(2);

            startDate = startDate.minusDays(settings.historyLookBackDays());
            Map<LocalDate, OHLCVBar> historicalQuotes =
                    dataLoaderService.getHistoricalQuotes(positionItem.getSymbol(), startDate, LocalDate.now());

            portfolioHistoryData.put(positionItem, historicalQuotes);
            points = Math.max(points, historicalQuotes.size());

            // Fills in gaps
            int correctedCount = dataLoaderService.interpolateMissingData(historicalQuotes, startDate);

            dataLoaderService.waitDelayTime();
        }

        long startTime = Instant.now().toEpochMilli();

        // Calculate the sum of the portfolio positions
        double[] assetWeights = positions.stream().mapToDouble(PortfolioPosition::getWeight).toArray();
        double[] assetValues = positions.stream().mapToDouble(PortfolioPosition::getCurrentValue).toArray();
        var portfolioValue = Arrays.stream(assetValues).sum();

        // Computes the weighted log returns as the daily price change percentage matrix
        var logReturnsMatrix = matrixServices.calculateWeightedLogReturnsPercentageChange(portfolioHistoryData,
                settings.rollingWindowDays());

        // Creates covariance matrix
        var covariantMatrix = varServices.createCovariantMatrix(logReturnsMatrix);

        // Compute the variance standard deviation (sigma)
        var variance = varServices.calculateVarianceSigma(covariantMatrix, positions);
        var zScore = varServices.calculateZScore(settings.confidenceLevel());
        var totalVaR = varServices.calculateVaRValue(variance, zScore);
        var pctTotalVaR = totalVaR / portfolioValue;

        // ---- Value-at-Risk Summary Data
        // Creates VaR amounts and percentages based on the confidence levels [computes Z-Score normal distributions]
        var parametricVaRValues = varServices.calculateRiskDecomposition(covariantMatrix, positions, portfolioValue, zScore);

        // ---- Monte Carlo Simulation setup
        // Creates Cholesky Decomposition matrix and uses the L matrix value
        var choleskyLMatrix = varServices.performCholeskyDecomposition(covariantMatrix);

        var monteCarloSimData = simulationServices.performMonteCarloSimulation(assetWeights, logReturnsMatrix, choleskyLMatrix,
                settings.monteCarloTrialCount(), portfolioValue, variance, settings.timeHorizonDays());

        // ---- Historical Simulation setup
        var portfolioHistoricalData = matrixServices.transformHistoryPricesToMatrix(portfolioHistoryData);
        var historicalData = simulationServices.generateHistoricalBacktestSimulation(portfolioHistoricalData,
                assetValues, settings.rollingWindowDays(), settings.confidenceLevel());

        var parametricMethodData = new ParametricMethod(zScore, 0.0, parametricVaRValues);
        var portfolioData = new PortfolioData(portfolioValue, variance, assetWeights);

        long analysisTimeMs = Instant.now().toEpochMilli() - startTime;

        return new AnalysisResponse(
                true, totalVaR, pctTotalVaR, settings.timeHorizonDays(), settings.confidenceLevel(),
                settings.historyLookBackDays(), parametricMethodData, portfolioData, monteCarloSimData,
                historicalData, analysisTimeMs, ""
        );

    }
}