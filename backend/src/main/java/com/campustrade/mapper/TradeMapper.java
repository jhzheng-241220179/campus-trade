
package com.campustrade.mapper;

import com.campustrade.model.Trade;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface TradeMapper {

    // 根据交易ID查询正式交易。
    @Select("""
            SELECT *
            FROM trades
            WHERE id = #{id}
            """)
    Trade findById(
            @Param("id") Long id
    );

    // 锁定指定正式交易。
    @Select("""
            SELECT *
            FROM trades
            WHERE id = #{id}
            FOR UPDATE
            """)
    Trade findByIdForUpdate(
            @Param("id") Long id
    );

    // 根据预约轮次查询对应正式交易。
    @Select("""
            SELECT *
            FROM trades
            WHERE round_id = #{roundId}
            """)
    Trade findByRoundId(
            @Param("roundId") Long roundId
    );

    // 查询商品当前正在进行的正式交易。
    @Select("""
            SELECT *
            FROM trades
            WHERE active_product_id = #{productId}
            """)
    Trade findActiveByProductId(
            @Param("productId") Long productId
    );

    // 查询并锁定商品当前正在进行的交易。
    @Select("""
            SELECT *
            FROM trades
            WHERE active_product_id = #{productId}
            FOR UPDATE
            """)
    Trade findActiveByProductIdForUpdate(
            @Param("productId") Long productId
    );

    // 创建正式交易记录。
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
        // 查询正式交易对方当前设置的联系方式。
    @Select("""
            SELECT contact_type AS contactType,
                   contact_value AS contactValue
            FROM users
            WHERE id = #{userId}
              AND status = 'ACTIVE'
              AND email_verified = TRUE
            """)
    com.campustrade.dto.ContactResponse findContactByUserId(
            @Param("userId") Long userId
    );
        // 更新交易双方的履约确认信息及交易状态。
    @org.apache.ibatis.annotations.Update("""
            UPDATE trades
            SET seller_confirmed_at = #{trade.sellerConfirmedAt},
                buyer_confirmed_at = #{trade.buyerConfirmedAt},
                completed_at = #{trade.completedAt},
                status = #{trade.status},
                version = version + 1
            WHERE id = #{trade.id}
              AND status = 'IN_PROGRESS'
              AND version = #{trade.version}
            """)
    int updateFulfillmentConfirmation(
            @Param("trade") Trade trade
    );
}
