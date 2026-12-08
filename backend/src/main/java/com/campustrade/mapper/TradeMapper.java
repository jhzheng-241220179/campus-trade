package com.campustrade.mapper;

import com.campustrade.dto.ContactResponse;
import com.campustrade.model.Trade;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface TradeMapper {

    @Select("""
            SELECT *
            FROM trades
            WHERE id = #{id}
            """)
    Trade findById(
            @Param("id") Long id
    );

    @Select("""
            SELECT *
            FROM trades
            WHERE id = #{id}
            FOR UPDATE
            """)
    Trade findByIdForUpdate(
            @Param("id") Long id
    );

    @Select("""
            SELECT *
            FROM trades
            WHERE round_id = #{roundId}
            """)
    Trade findByRoundId(
            @Param("roundId") Long roundId
    );

    @Select("""
            SELECT *
            FROM trades
            WHERE active_product_id = #{productId}
            """)
    Trade findActiveByProductId(
            @Param("productId") Long productId
    );

    @Select("""
            SELECT *
            FROM trades
            WHERE active_product_id = #{productId}
            FOR UPDATE
            """)
    Trade findActiveByProductIdForUpdate(
            @Param("productId") Long productId
    );

    @Insert("""
            INSERT INTO trades (
                product_id,
                round_id,
                reservation_id,
                seller_id,
                buyer_id,
                price,
                status,
                fulfillment_deadline,
                created_at
            )
            VALUES (
                #{productId},
                #{roundId},
                #{reservationId},
                #{sellerId},
                #{buyerId},
                #{price},
                #{status},
                #{fulfillmentDeadline},
                #{createdAt}
            )
            """)
    @Options(
            useGeneratedKeys = true,
            keyProperty = "id"
    )
    int insert(Trade trade);

    @Select("""
            SELECT contact_type AS contactType,
                   contact_value AS contactValue
            FROM users
            WHERE id = #{userId}
              AND status = 'ACTIVE'
              AND email_verified = TRUE
            """)
    ContactResponse findContactByUserId(
            @Param("userId") Long userId
    );

    @Update("""
            UPDATE trades
            SET seller_confirmed_at = #{trade.sellerConfirmedAt},
                buyer_confirmed_at = #{trade.buyerConfirmedAt},
                completed_at = #{trade.completedAt},

                pending_request_type =
                    CASE
                        WHEN #{trade.status} = 'COMPLETED'
                        THEN NULL
                        ELSE pending_request_type
                    END,

                pending_request_by =
                    CASE
                        WHEN #{trade.status} = 'COMPLETED'
                        THEN NULL
                        ELSE pending_request_by
                    END,

                pending_requested_at =
                    CASE
                        WHEN #{trade.status} = 'COMPLETED'
                        THEN NULL
                        ELSE pending_requested_at
                    END,

                pending_request_version =
                    CASE
                        WHEN #{trade.status} = 'COMPLETED'
                        THEN NULL
                        ELSE pending_request_version
                    END,

                status = #{trade.status},
                version = version + 1

            WHERE id = #{trade.id}
              AND status = 'IN_PROGRESS'
              AND version = #{trade.version}
            """)
    int updateFulfillmentConfirmation(
            @Param("trade") Trade trade
    );

    @Update("""
            UPDATE trades
            SET fulfillment_deadline =
                    #{trade.fulfillmentDeadline},

                extended_at =
                    #{trade.extendedAt},

                pending_request_type =
                    #{trade.pendingRequestType},

                pending_request_by =
                    #{trade.pendingRequestBy},

                pending_requested_at =
                    #{trade.pendingRequestedAt},

                pending_request_version =
                    #{trade.pendingRequestVersion},

                version = version + 1

            WHERE id = #{trade.id}
              AND status = 'IN_PROGRESS'
              AND version = #{trade.version}
            """)
    int updateNegotiation(
            @Param("trade") Trade trade
    );
        @Update("""
            UPDATE trades
            SET status = 'CANCELLED',
                cancelled_at = #{trade.cancelledAt},
                cancellation_reason = #{trade.cancellationReason},
                cancellation_detail = #{trade.cancellationDetail},

                pending_request_type = NULL,
                pending_request_by = NULL,
                pending_requested_at = NULL,
                pending_request_version = NULL,

                version = version + 1

            WHERE id = #{trade.id}
              AND status = 'IN_PROGRESS'
              AND version = #{trade.version}
            """)
    int cancelTrade(
            @Param("trade") Trade trade
    );
        @Select("""
            SELECT id
            FROM trades
            WHERE status = 'IN_PROGRESS'
              AND fulfillment_deadline <= #{now}
            ORDER BY fulfillment_deadline ASC, id ASC
            LIMIT #{limit}
            """)
    java.util.List<Long> findExpiredTradeIds(
            @Param("now") java.time.LocalDateTime now,
            @Param("limit") int limit
    );
}