package com.kelly.varengine.records;

public record AnalysisSettings(int monteCarloTrialCount, int historyLookBackDays,
                               int rollingWindowDays, double confidenceLevel, int timeHorizonDays) { }
