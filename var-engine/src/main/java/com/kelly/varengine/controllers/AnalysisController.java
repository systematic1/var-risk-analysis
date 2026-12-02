package com.kelly.varengine.controllers;

import com.kelly.varengine.enums.AssetClassEnum;
import com.kelly.varengine.models.PortfolioPosition;
import com.kelly.varengine.records.AnalysisResponse;
import com.kelly.varengine.services.AnalysisService;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.List;

@RestController
@RequestMapping("/api")
public class AnalysisController {
    private final AnalysisService analysisService;

    public AnalysisController(AnalysisService analysisService) {
        this.analysisService = analysisService;
    }

    @PostMapping("/analysis")
    public AnalysisResponse RunAnalysis(@RequestBody List<PortfolioPosition> positions) {
        try {
            return this.analysisService.RunAnalysis(positions);
        }
        catch (Exception ex) {
            System.out.println("!! EXCEPTION:");
            System.out.println(ex.getMessage());

            return new AnalysisResponse(false, 0, 0, 0, 0, 0,
                    null, null, null, null, 0, ex.getMessage());
        }
    }

    @GetMapping("/analysis")
    public AnalysisResponse RunAnalysis_Get() {
        List<PortfolioPosition> positions = new ArrayList<>();

        positions.add(new PortfolioPosition(111111, AssetClassEnum.Equity, "AAPL", 2581000d, 1000, 0.50));
        positions.add(new PortfolioPosition(222222, AssetClassEnum.Derivative, "MSFT", 3528000d, 200, 0.20));
        positions.add(new PortfolioPosition(333333, AssetClassEnum.FixedIncomeBond, "GOOG", 5285300d, 500, 0.30));

        try {
            return this.analysisService.RunAnalysis(positions);
        }
        catch (Exception ex) {
            System.out.println("!! EXCEPTION:");
            System.out.println(ex.getMessage());

            return new AnalysisResponse(false, 0, 0, 0, 0, 0,
                    null, null, null, null, 0, ex.getMessage());
        }
    }
}
