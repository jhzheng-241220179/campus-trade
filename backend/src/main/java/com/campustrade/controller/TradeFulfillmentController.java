package com.campustrade.controller;

import com.campustrade.common.ApiResponse;
import com.campustrade.dto.TradeConfirmationResponse;
import com.campustrade.security.CurrentUserIdResolver;
import com.campustrade.service.TradeFulfillmentService;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/trades")
public class TradeFulfillmentController {

    private final TradeFulfillmentService
            tradeFulfillmentService;

    private final CurrentUserIdResolver
            currentUserIdResolver;

    public TradeFulfillmentController(
            TradeFulfillmentService tradeFulfillmentService,
            CurrentUserIdResolver currentUserIdResolver
    ) {

        this.tradeFulfillmentService =
                tradeFulfillmentService;

        this.currentUserIdResolver =
                currentUserIdResolver;
    }

    @PostMapping("/{tradeId}/confirm")
    public ApiResponse<TradeConfirmationResponse>
            confirmFulfillment(
                    @PathVariable Long tradeId,
                    Authentication authentication
            ) {

        if (tradeId <= 0) {

            throw new IllegalArgumentException(
                    "交易ID必须大于0"
            );
        }

        Long userId =
                currentUserIdResolver
                        .requireCurrentUserId(
                                authentication
                        );

        return ApiResponse.success(
                tradeFulfillmentService.confirmFulfillment(
                        tradeId,
                        userId
                )
        );
    }
}