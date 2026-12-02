package com.kelly.varengine.records;

public record AnalysisSettings(int monteCarloTrialCount, int historyLookBackDays,
                               int lookBackTradeDays, double confidenceLevel, int timeHorizonDays) { }
