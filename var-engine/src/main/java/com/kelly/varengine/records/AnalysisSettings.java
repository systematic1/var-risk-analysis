package com.kelly.varengine.records;

public record AnalysisSettings(int monteCarloTrialCount, int historyLookBackDays,
                               double confidenceLevel, int timeHorizonDays) { }
