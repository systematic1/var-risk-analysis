package com.kelly.varengine.models;

import com.kelly.varengine.enums.AssetClassEnum;

public class PortfolioPosition {
    private int assetId;
    private AssetClassEnum assetClass;
    private String symbol;
    private double currentValue;
    private int quantity;
    private double weight;

    public PortfolioPosition() { }

    public PortfolioPosition(int assetId, AssetClassEnum assetClass, String symbol,
                             double currentValue, int quantity, double weight)
    {
        this.assetId = assetId;
        this.assetClass = assetClass;
        this.symbol = symbol;
        this.currentValue = currentValue;
        this.quantity = quantity;
        this.weight = weight;
    }

    public int getAssetId() { return assetId; }
    public void setAssetId(int value) { assetId = value; }

    public AssetClassEnum getAssetClass() { return assetClass; }
    public void setAssetClass(AssetClassEnum value) { assetClass = value; }

    public String getSymbol() { return symbol; }
    public void setSymbol(String value) { symbol = value; }

    public double getCurrentValue() { return currentValue; }
    public void setCurrentValue(double value) { currentValue = value; }

    public int getQuantity() { return quantity; }
    public void setQuantity(int value) { quantity = value; }

    public double getWeight() { return weight; }
    public void setWeight(double value) { weight = value; }

    public boolean equals(PortfolioPosition other) {
        return this.assetId == other.assetId
                && this.symbol.equals(other.symbol)
                && this.assetClass.equals(other.assetClass)
                && this.currentValue == other.currentValue
                && this.quantity == other.quantity
                && this.weight == other.weight;
    }
}
