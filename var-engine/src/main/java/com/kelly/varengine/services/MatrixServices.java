package com.kelly.varengine.services;

import com.kelly.varengine.models.OHLCVBar;
import com.kelly.varengine.models.PortfolioPosition;

import org.apache.logging.log4j.util.PropertySource;
import org.nd4j.common.io.Assert;
import org.nd4j.linalg.api.ndarray.INDArray;
import org.nd4j.linalg.factory.Nd4j;
import org.springframework.stereotype.Service;
import java.time.LocalDate;
import java.util.*;

@Service
public class MatrixServices {

    public INDArray calculateWeightedLogReturnsPercentageChange(
            Map<PortfolioPosition, Map<LocalDate, OHLCVBar>> portfolioHistoricalData,
            int lookBackDays) {

        int[] posIndex = {0};
        int[] pctChgIndex = {0};
        int[] lastPriceIndex = {0};
        var allDates = new ArrayList<LocalDate>(lookBackDays);
        int numPositions = portfolioHistoricalData.size();
        double[] assetWeights = new double[numPositions];
        double[] lastPrices = new double[numPositions];
        Object[] positionData = new Object[numPositions];

        // Get all possible dates across all asset history data into a single set
        portfolioHistoricalData.forEach((position, barData) -> {
            if (allDates.size() < lookBackDays) {
                LocalDate[] datesDesc = barData.keySet().toArray(LocalDate[]::new);
                Arrays.sort(datesDesc, Comparator.reverseOrder());
                Arrays.stream(datesDesc).forEach(date -> {
                    if (!allDates.contains(date) && allDates.size() < lookBackDays)
                        allDates.add(date);
                });
            }

            assetWeights[posIndex[0]] = position.getWeight();
            positionData[posIndex[0]] = barData;
            lastPrices[posIndex[0]] = 0.0;
            posIndex[0]++;
        });

        Assert.isTrue(allDates.size() >= lookBackDays,
                "There are not enough dates available (" + allDates.size() +
                        ") for the lookback window days (" + lookBackDays + ")");

        Collections.sort(allDates);
        INDArray pctChangeReturnsMatrix = Nd4j.zeros(allDates.size() - 1, numPositions);

        // Loop through all dates in the list, and compute the sum percent daily change for all assets on that day
        allDates.forEach((date) -> {
            lastPriceIndex[0] = 0;

            for (int index = 0; index < positionData.length; index++) {
                // We can only compute if the asset contains a valid bar for that date
                var dateBars = (Map<LocalDate, OHLCVBar>) positionData[index];
                if (dateBars.containsKey(date)) {
                    double price = dateBars.get(date).getAdjClosePrice();

                    if (pctChgIndex[0] > 0) {   // Must skip the first index
                        double lastPrice = lastPrices[lastPriceIndex[0]];
                        // Logarithmic return times weight and then to percentage
                        double change = lastPrice > 0 ? Math.log(price / lastPrice) : 0.0;
                        double wtChange = change * assetWeights[index]; //position.getWeight();
                        double pctChgReturn = Math.exp(wtChange) - 1.0;
                        pctChangeReturnsMatrix.put(pctChgIndex[0] - 1, lastPriceIndex[0], pctChgReturn);
                    }

                    lastPrices[lastPriceIndex[0]] = price;
                }
                lastPriceIndex[0]++;
            }
            pctChgIndex[0]++;
        });

        return pctChangeReturnsMatrix;
    }

    public INDArray transformHistoryPricesToMatrix(Map<PortfolioPosition, Map<LocalDate, OHLCVBar>> portfolioHistoricalData) {
        var allDates = new ArrayList<LocalDate>(1_024);
        int numPositions = portfolioHistoricalData.size();

        // Get all possible dates across all asset history data into a single set
        portfolioHistoricalData.forEach((position, barData) -> {
            barData.keySet().forEach(date -> {
                if (!allDates.contains(date))
                    allDates.add(date);
            });
        });

        Collections.sort(allDates);
        INDArray returnsMatrix = Nd4j.zeros(allDates.size(), numPositions);
        PortfolioPosition[] positions = portfolioHistoricalData.keySet()
                .toArray(new PortfolioPosition[0]);

        portfolioHistoricalData.forEach((position, dateBars) -> {
            double[] lastPrice = { 0.0 };
            int[] posIndex = { -1 };
            for (int index = 0; index < positions.length && posIndex[0] == -1; index++) {
                if (positions[index].equals(position))
                    posIndex[0] = index;
            }

            Assert.isTrue(posIndex[0] >= 0);

            dateBars.entrySet().forEach(entry -> {
                int dateIndex = allDates.indexOf(entry.getKey());
                double price = (dateIndex >= 0) ? entry.getValue().getAdjClosePrice() : lastPrice[0];
                lastPrice[0] = price;

                returnsMatrix.put(dateIndex, posIndex[0], price);
            });
        });

        return returnsMatrix;
    }
}
