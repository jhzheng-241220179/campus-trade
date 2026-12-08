package com.campustrade.controller;

import com.campustrade.common.ApiResponse;
import com.campustrade.dto.AdminTradeCancelRequest;
import com.campustrade.dto.TradeNegotiationResponse;
import com.campustrade.service.TradeGovernanceService;

import jakarta.validation.Valid;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/trades")
public class AdminTradeController {

    private final TradeGovernanceService governanceService;

    public AdminTradeController(
            TradeGovernanceService governanceService
    ) {
        this.governanceService = governanceService;
    }

    @PostMapping("/{tradeId}/cancel")
    public ApiResponse<TradeNegotiationResponse> cancelTrade(
            @PathVariable Long tradeId,
            @Valid @RequestBody AdminTradeCancelRequest request
    ) {

        return ApiResponse.success(
                governanceService.adminCancelTrade(
                        tradeId,
                        request.reason()
                )
        );
    }
}