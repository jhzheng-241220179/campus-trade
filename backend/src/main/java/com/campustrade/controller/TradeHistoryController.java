package com.campustrade.controller;

import com.campustrade.common.ApiResponse;
import com.campustrade.dto.MyTradeDetailResponse;
import com.campustrade.dto.TradePageResponse;
import com.campustrade.model.TradeStatus;
import com.campustrade.security.CurrentUserIdResolver;
import com.campustrade.service.TradeHistoryService;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class TradeHistoryController {

    private final TradeHistoryService historyService;

    private final CurrentUserIdResolver currentUserIdResolver;

    public TradeHistoryController(
            TradeHistoryService historyService,
            CurrentUserIdResolver currentUserIdResolver
    ) {
        this.historyService = historyService;
        this.currentUserIdResolver = currentUserIdResolver;
    }

    @GetMapping("/api/trades/mine")
    public ApiResponse<TradePageResponse> getMyTrades(
            @RequestParam(required = false)
            TradeStatus status,

            @RequestParam(defaultValue = "1")
            int page,

            @RequestParam(defaultValue = "20")
            int size,

            Authentication authentication
    ) {

        Long userId =
                currentUserIdResolver.requireCurrentUserId(
                        authentication
                );

        return ApiResponse.success(
                historyService.getMyTrades(
                        userId,
                        status,
                        page,
                        size
                )
        );
    }

    @GetMapping("/api/trades/{tradeId}")
    public ApiResponse<MyTradeDetailResponse> getMyTrade(
            @PathVariable Long tradeId,

            Authentication authentication
    ) {

        Long userId =
                currentUserIdResolver.requireCurrentUserId(
                        authentication
                );

        return ApiResponse.success(
                historyService.getMyTrade(
                        tradeId,
                        userId
                )
        );
    }

    @GetMapping("/api/admin/trades")
    public ApiResponse<TradePageResponse> getAdminTrades(
            @RequestParam(required = false)
            TradeStatus status,

            @RequestParam(defaultValue = "1")
            int page,

            @RequestParam(defaultValue = "20")
            int size
    ) {

        return ApiResponse.success(
                historyService.getAdminTrades(
                        status,
                        page,
                        size
                )
        );
    }
}