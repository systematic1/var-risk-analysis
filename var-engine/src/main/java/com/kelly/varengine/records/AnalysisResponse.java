package com.kelly.varengine.records;

public record AnalysisResponse(boolean isSuccess, double varValue, double varPercent,
                               int timeHorizonDays, double confidenceLevel, int historyLookbackDays,
                               ParametricMethod parametricMethod, PortfolioData portfolio,
                               MonteCarloSimulation monteCarloSimulation,
                               HistoricalBacktestSimulation historicalSimulation,
                               long analysisTimeMs, String details) { }

