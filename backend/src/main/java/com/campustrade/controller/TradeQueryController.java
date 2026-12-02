package com.campustrade.controller;

import com.campustrade.common.ApiResponse;
import com.campustrade.dto.PublicProductResponse;
import com.campustrade.dto.TradeDetailResponse;
import com.campustrade.security.CurrentUserIdResolver;
import com.campustrade.service.TradeQueryService;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/products/{productId}/trade")
public class TradeQueryController {

    private final TradeQueryService tradeQueryService;

    private final CurrentUserIdResolver currentUserIdResolver;

    public TradeQueryController(
            TradeQueryService tradeQueryService,
            CurrentUserIdResolver currentUserIdResolver
    ) {
        this.tradeQueryService = tradeQueryService;
        this.currentUserIdResolver =
                currentUserIdResolver;
    }

    // 查询当前用户参与的有效正式交易。
    @GetMapping("/mine")
    public ApiResponse<TradeDetailResponse> getMyTrade(
            @PathVariable Long productId,
            Authentication authentication
    ) {
        Long userId = currentUserIdResolver
                .requireCurrentUserId(authentication);

        return ApiResponse.success(
                tradeQueryService.getMyActiveTrade(
                        productId,
                        userId
                )
        );
    }

    // 查询交易参与者有权访问的商品详情。
    @GetMapping("/product")
    public ApiResponse<PublicProductResponse> getTradingProduct(
            @PathVariable Long productId,
            Authentication authentication
    ) {
        Long userId = currentUserIdResolver
                .requireCurrentUserId(authentication);

        return ApiResponse.success(
                tradeQueryService.getTradingProduct(
                        productId,
                        userId
                )
        );
    }
}