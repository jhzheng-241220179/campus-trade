
package com.campustrade.controller;

import com.campustrade.common.ApiResponse;
import com.campustrade.dto.TradeMatchingResponse;
import com.campustrade.security.CurrentUserIdResolver;
import com.campustrade.service.TradeMatchingService;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/products/{productId}/matching")
public class TradeMatchingController {

    private final TradeMatchingService tradeMatchingService;

    private final CurrentUserIdResolver currentUserIdResolver;

    public TradeMatchingController(
            TradeMatchingService tradeMatchingService,
            CurrentUserIdResolver currentUserIdResolver
    ) {
        this.tradeMatchingService = tradeMatchingService;
        this.currentUserIdResolver = currentUserIdResolver;
    }

    @PostMapping
    public ApiResponse<TradeMatchingResponse> startMatching(
            @PathVariable Long productId,
            @RequestParam("roundId") Long roundId,
            Authentication authentication
    ) {
        if (productId <= 0) {
            throw new IllegalArgumentException(
                    "商品ID必须大于0"
            );
        }

        if (roundId <= 0) {
            throw new IllegalArgumentException(
                    "预约轮次ID必须大于0"
            );
        }

        Long sellerId = currentUserIdResolver
                .requireCurrentUserId(authentication);

        return ApiResponse.success(
                tradeMatchingService.startMatching(
                        productId,
                        sellerId,
                        roundId
                )
        );
    }
}
