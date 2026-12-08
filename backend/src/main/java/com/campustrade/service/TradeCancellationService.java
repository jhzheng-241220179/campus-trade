package com.campustrade.service;

import com.campustrade.exception.ProductConflictException;
import com.campustrade.mapper.ProductMapper;
import com.campustrade.mapper.TradeMapper;
import com.campustrade.model.Product;
import com.campustrade.model.Trade;
import com.campustrade.model.TradeStatus;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Set;

@Service
public class TradeCancellationService {

    private static final Set<String> ALLOWED_REASONS =
            Set.of(
                    "MUTUAL_AGREEMENT",
                    "TIMEOUT",
                    "ADMIN_CANCELLED",
                    "ADMIN_OFF_SHELF",
                    "ACCOUNT_BANNED"
            );

    private final TradeMapper tradeMapper;
    private final ProductMapper productMapper;

    public TradeCancellationService(
            TradeMapper tradeMapper,
            ProductMapper productMapper
    ) {
        this.tradeMapper = tradeMapper;
        this.productMapper = productMapper;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void cancelLockedTrade(
            Trade trade,
            Product product,
            String reason,
            String detail,
            LocalDateTime now
    ) {

        if (trade == null || product == null || now == null) {
            throw new IllegalArgumentException(
                    "交易取消参数不完整"
            );
        }

        if (reason == null
                || !ALLOWED_REASONS.contains(reason)) {

            throw new IllegalArgumentException(
                    "不支持的交易取消原因"
            );
        }

        String normalizedDetail =
                detail == null ? null : detail.strip();

        if (normalizedDetail != null
                && normalizedDetail.isBlank()) {

            normalizedDetail = null;
        }

        if (normalizedDetail != null
                && normalizedDetail.codePointCount(
                        0,
                        normalizedDetail.length()
                ) > 255) {

            throw new IllegalArgumentException(
                    "取消说明不能超过255个字符"
            );
        }

        if ("ADMIN_CANCELLED".equals(reason)
                && normalizedDetail == null) {

            throw new IllegalArgumentException(
                    "管理员主动取消必须填写原因"
            );
        }

        if (trade.getStatus() != TradeStatus.IN_PROGRESS) {

            throw new ProductConflictException(
                    "当前交易已经结束"
            );
        }

        if (!trade.getProductId().equals(product.getId())
                || !trade.getSellerId().equals(
                        product.getSellerId()
                )) {

            throw new IllegalStateException(
                    "正式交易与商品关联关系异常"
            );
        }

        if (!"TRADING".equals(product.getStatus())) {

            throw new IllegalStateException(
                    "正式交易与商品状态不一致"
            );
        }

        int nextTradeVersion =
                Math.incrementExact(trade.getVersion());

        int nextProductVersion =
                Math.incrementExact(product.getVersion());

        trade.setStatus(TradeStatus.CANCELLED);
        trade.setCancelledAt(now);
        trade.setCancellationReason(reason);
        trade.setCancellationDetail(normalizedDetail);
        trade.clearPendingRequest();

        int tradeRows =
                tradeMapper.cancelTrade(trade);

        if (tradeRows != 1) {

            throw new ProductConflictException(
                    "交易取消状态更新失败"
            );
        }

        int productRows =
                productMapper.offShelfTradingProduct(
                        product.getId(),
                        product.getSellerId(),
                        product.getVersion()
                );

        if (productRows != 1) {

            throw new ProductConflictException(
                    "取消交易后的商品下架失败"
            );
        }

        trade.setVersion(nextTradeVersion);

        product.setStatus("OFF_SHELF");
        product.setVersion(nextProductVersion);
    }
}