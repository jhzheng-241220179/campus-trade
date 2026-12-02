package com.campustrade.service;

import com.campustrade.dto.PublicProductResponse;
import com.campustrade.dto.TradeDetailResponse;
import com.campustrade.exception.ProductNotFoundException;
import com.campustrade.mapper.ProductMapper;
import com.campustrade.mapper.TradeMapper;
import com.campustrade.model.Product;
import com.campustrade.model.Trade;
import com.campustrade.model.TradeStatus;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

@Service
public class TradeQueryService {

    private final TradeMapper tradeMapper;
    private final ProductMapper productMapper;
    private final Clock clock;

    public TradeQueryService(
            TradeMapper tradeMapper,
            ProductMapper productMapper,
            Clock clock
    ) {
        this.tradeMapper = tradeMapper;
        this.productMapper = productMapper;
        this.clock = clock;
    }

    // =================================================
    // 查询当前用户参与的有效正式交易
    // =================================================

    @Transactional(
            readOnly = true,
            isolation = Isolation.REPEATABLE_READ
    )
    public TradeDetailResponse getMyActiveTrade(
            Long productId,
            Long userId
    ) {
        validateRequest(productId, userId);

        Trade trade =
                findParticipatingTrade(
                        productId,
                        userId
                );

        // 当前用户没有参与该商品的有效交易。
        if (trade == null) {
            return null;
        }

        Product product =
                productMapper.findById(productId);

        if (!isTradingProduct(product, trade)) {
            throw new IllegalStateException(
                    "正式交易与商品状态不一致"
            );
        }

        // 当前用户已经通过交易参与者权限校验。
        // 根据当前用户身份确定交易对方。
        Long counterpartyId =
                userId.equals(trade.getSellerId())
                        ? trade.getBuyerId()
                        : trade.getSellerId();

        com.campustrade.dto.ContactResponse
                counterpartyContact =
                tradeMapper.findContactByUserId(
                        counterpartyId
                );

        return TradeDetailResponse.from(
                trade,
                now(),
                counterpartyContact
        );
    }

    // =================================================
    // 查询交易参与者有权查看的商品详情
    // =================================================

    @Transactional(
            readOnly = true,
            isolation = Isolation.REPEATABLE_READ
    )
    public PublicProductResponse getTradingProduct(
            Long productId,
            Long userId
    ) {
        validateRequest(productId, userId);

        Trade trade =
                findParticipatingTrade(
                        productId,
                        userId
                );

        if (trade == null) {
            throw new ProductNotFoundException(
                    productId
            );
        }

        Product product =
                productMapper.findById(productId);

        if (!isTradingProduct(product, trade)) {
            throw new ProductNotFoundException(
                    productId
            );
        }

        return PublicProductResponse.from(product);
    }

    // =================================================
    // 资源级权限校验
    // =================================================

    private Trade findParticipatingTrade(
            Long productId,
            Long userId
    ) {
        Trade trade =
                tradeMapper.findActiveByProductId(
                        productId
                );

        if (trade == null
                || trade.getStatus()
                    != TradeStatus.IN_PROGRESS
                || !productId.equals(
                        trade.getProductId()
                )) {
            return null;
        }

        boolean participant =
                userId.equals(trade.getSellerId())
                || userId.equals(trade.getBuyerId());

        return participant ? trade : null;
    }

    private boolean isTradingProduct(
            Product product,
            Trade trade
    ) {
        return product != null
                && trade.getProductId().equals(
                        product.getId()
                )
                && trade.getSellerId().equals(
                        product.getSellerId()
                )
                && "TRADING".equals(
                        product.getStatus()
                );
    }

    private void validateRequest(
            Long productId,
            Long userId
    ) {
        if (productId == null || productId <= 0) {
            throw new IllegalArgumentException(
                    "商品ID必须大于0"
            );
        }

        if (userId == null || userId <= 0) {
            throw new AccessDeniedException(
                    "请先登录"
            );
        }
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock)
                .truncatedTo(ChronoUnit.MILLIS);
    }
}