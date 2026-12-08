package com.campustrade.service;

import com.campustrade.dto.TradeNegotiationResponse;
import com.campustrade.exception.ProductConflictException;
import com.campustrade.mapper.ProductMapper;
import com.campustrade.mapper.TradeMapper;
import com.campustrade.model.Product;
import com.campustrade.model.Trade;
import com.campustrade.model.TradeStatus;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

@Service
public class TradeGovernanceService {

    private final JdbcTemplate jdbcTemplate;
    private final ProductMapper productMapper;
    private final TradeMapper tradeMapper;
    private final TradeCancellationService cancellationService;
    private final Clock clock;

    public TradeGovernanceService(
            JdbcTemplate jdbcTemplate,
            ProductMapper productMapper,
            TradeMapper tradeMapper,
            TradeCancellationService cancellationService,
            Clock clock
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.productMapper = productMapper;
        this.tradeMapper = tradeMapper;
        this.cancellationService = cancellationService;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void cancelTradesForBannedUser(Long userId) {

        List<Long> productIds = jdbcTemplate.query(
                """
                SELECT id
                FROM products
                WHERE seller_id = ?

                UNION

                SELECT product_id AS id
                FROM trades
                WHERE status = 'IN_PROGRESS'
                  AND buyer_id = ?

                ORDER BY id
                """,
                (rs, rowNum) -> rs.getLong("id"),
                userId,
                userId
        );

        for (Long productId : productIds) {

            Product product =
                    productMapper.findByIdForUpdate(
                            productId
                    );

            if (product == null) {
                continue;
            }

            Trade trade =
                    tradeMapper.findActiveByProductIdForUpdate(
                            productId
                    );

            if (trade == null) {
                continue;
            }

            boolean participant =
                    userId.equals(trade.getSellerId())
                    || userId.equals(trade.getBuyerId());

            if (!participant) {
                continue;
            }

            cancellationService.cancelLockedTrade(
                    trade,
                    product,
                    "ACCOUNT_BANNED",
                    null,
                    now()
            );
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void cancelTradeForOffShelf(
            Product product
    ) {

        if (product == null
                || !"TRADING".equals(product.getStatus())) {

            throw new ProductConflictException(
                    "商品当前不处于正式交易状态"
            );
        }

        Trade trade =
                tradeMapper.findActiveByProductIdForUpdate(
                        product.getId()
                );

        if (trade == null) {

            throw new IllegalStateException(
                    "交易中商品不存在对应的有效交易"
            );
        }

        cancellationService.cancelLockedTrade(
                trade,
                product,
                "ADMIN_OFF_SHELF",
                null,
                now()
        );
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TradeNegotiationResponse adminCancelTrade(
            Long tradeId,
            String detail
    ) {

        if (tradeId == null || tradeId <= 0) {

            throw new IllegalArgumentException(
                    "交易ID必须大于0"
            );
        }

        if (detail == null || detail.isBlank()) {

            throw new IllegalArgumentException(
                    "管理员主动取消必须填写原因"
            );
        }

        String normalizedDetail = detail.strip();

        if (normalizedDetail.codePointCount(
                0,
                normalizedDetail.length()
        ) > 255) {

            throw new IllegalArgumentException(
                    "取消说明不能超过255个字符"
            );
        }

        Trade snapshot =
                tradeMapper.findById(tradeId);

        if (snapshot == null) {
            throw tradeNotFound();
        }

        if (snapshot.getStatus()
                != TradeStatus.IN_PROGRESS) {

            throw new ProductConflictException(
                    "当前交易已经结束"
            );
        }

        Product product =
                productMapper.findByIdForUpdate(
                        snapshot.getProductId()
                );

        if (product == null) {

            throw new IllegalStateException(
                    "正式交易关联商品不存在"
            );
        }

        Trade trade =
                tradeMapper.findByIdForUpdate(tradeId);

        if (trade == null) {
            throw tradeNotFound();
        }

        if (!snapshot.getProductId().equals(
                trade.getProductId()
        ) || !snapshot.getSellerId().equals(
                trade.getSellerId()
        ) || !snapshot.getBuyerId().equals(
                trade.getBuyerId()
        )) {

            throw new IllegalStateException(
                    "正式交易关联关系异常"
            );
        }

        if (trade.getStatus()
                != TradeStatus.IN_PROGRESS) {

            throw new ProductConflictException(
                    "当前交易已经结束"
            );
        }

        LocalDateTime now = now();

        cancellationService.cancelLockedTrade(
                trade,
                product,
                "ADMIN_CANCELLED",
                normalizedDetail,
                now
        );

        return TradeNegotiationResponse.from(
                trade,
                now
        );
    }

    private ResponseStatusException tradeNotFound() {

        return new ResponseStatusException(
                HttpStatus.NOT_FOUND,
                "正式交易不存在"
        );
    }

    private LocalDateTime now() {

        return LocalDateTime.now(clock)
                .truncatedTo(ChronoUnit.MILLIS);
    }
}