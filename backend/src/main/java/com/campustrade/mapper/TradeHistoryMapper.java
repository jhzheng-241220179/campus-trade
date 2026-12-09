package com.campustrade.mapper;

import com.campustrade.dto.TradeListItemResponse;
import com.campustrade.model.TradeStatus;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface TradeHistoryMapper {

    @Select("""
            SELECT
                t.id AS tradeId,
                t.product_id AS productId,
                p.title AS productTitle,
                t.seller_id AS sellerId,
                t.buyer_id AS buyerId,
                t.price AS price,
                t.status AS status,
                t.created_at AS createdAt,
                t.fulfillment_deadline AS fulfillmentDeadline,
                t.seller_confirmed_at AS sellerConfirmedAt,
                t.buyer_confirmed_at AS buyerConfirmedAt,
                t.completed_at AS completedAt,
                t.cancelled_at AS cancelledAt,
                t.cancellation_reason AS cancellationReason

            FROM trades t

            JOIN products p
                ON p.id = t.product_id

            WHERE (
                t.seller_id = #{userId}
                OR t.buyer_id = #{userId}
            )

            AND (
                #{status} IS NULL
                OR t.status = #{status}
            )

            ORDER BY t.id DESC

            LIMIT #{limit}
            OFFSET #{offset}
            """)
    List<TradeListItemResponse> findMyTrades(
            @Param("userId") Long userId,
            @Param("status") TradeStatus status,
            @Param("limit") int limit,
            @Param("offset") long offset
    );

    @Select("""
            SELECT COUNT(*)
            FROM trades

            WHERE (
                seller_id = #{userId}
                OR buyer_id = #{userId}
            )

            AND (
                #{status} IS NULL
                OR status = #{status}
            )
            """)
    long countMyTrades(
            @Param("userId") Long userId,
            @Param("status") TradeStatus status
    );

    @Select("""
            SELECT
                t.id AS tradeId,
                t.product_id AS productId,
                p.title AS productTitle,
                t.seller_id AS sellerId,
                t.buyer_id AS buyerId,
                t.price AS price,
                t.status AS status,
                t.created_at AS createdAt,
                t.fulfillment_deadline AS fulfillmentDeadline,
                t.seller_confirmed_at AS sellerConfirmedAt,
                t.buyer_confirmed_at AS buyerConfirmedAt,
                t.completed_at AS completedAt,
                t.cancelled_at AS cancelledAt,
                t.cancellation_reason AS cancellationReason

            FROM trades t

            JOIN products p
                ON p.id = t.product_id

            WHERE (
                #{status} IS NULL
                OR t.status = #{status}
            )

            ORDER BY t.id DESC

            LIMIT #{limit}
            OFFSET #{offset}
            """)
    List<TradeListItemResponse> findAllTrades(
            @Param("status") TradeStatus status,
            @Param("limit") int limit,
            @Param("offset") long offset
    );

    @Select("""
            SELECT COUNT(*)
            FROM trades

            WHERE (
                #{status} IS NULL
                OR status = #{status}
            )
            """)
    long countAllTrades(
            @Param("status") TradeStatus status
    );
}