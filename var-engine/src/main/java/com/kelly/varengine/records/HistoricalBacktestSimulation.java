package com.kelly.varengine.records;

public record HistoricalBacktestSimulation(int testDays, int exceptionCount, double observedRate,
                                           double expectedRate, int maxCluster, int maxConsecutiveBreaches) { }
