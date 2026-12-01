
package com.campustrade.mapper;

import com.campustrade.model.ProductReservation;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface TradeMatchingMapper {

    // =================================================
    // 查询并锁定交易邀请及候补队列
    // =================================================

    @Select("""
            SELECT *
            FROM product_reservations
            WHERE invited_round_id = #{roundId}
            FOR UPDATE
            """)
    ProductReservation findInvitedForUpdate(
            @Param("roundId") Long roundId
    );

    @Select("""
            SELECT *
            FROM product_reservations
            WHERE round_id = #{roundId}
              AND status IN ('ACTIVE', 'INVITED')
            ORDER BY
                queue_position IS NULL ASC,
                queue_position ASC,
                reservation_order ASC
            FOR UPDATE
            """)
    List<ProductReservation> findMatchingQueueForUpdate(
            @Param("roundId") Long roundId
    );

    // =================================================
    // 买家接受邀请
    // =================================================

    @Update("""
            UPDATE product_reservations
            SET status = 'ACCEPTED',
                responded_at = #{now},
                queue_position = NULL,
                version = version + 1
            WHERE id = #{reservationId}
              AND round_id = #{roundId}
              AND buyer_id = #{buyerId}
              AND status = 'INVITED'
              AND invitation_deadline > #{now}
              AND version = #{version}
            """)
    int acceptInvitation(
            @Param("reservationId") Long reservationId,
            @Param("roundId") Long roundId,
            @Param("buyerId") Long buyerId,
            @Param("now") LocalDateTime now,
            @Param("version") Integer version
    );

    // =================================================
    // 买家拒绝邀请
    // =================================================

    @Update("""
            UPDATE product_reservations
            SET status = 'DECLINED',
                responded_at = #{now},
                queue_position = NULL,
                version = version + 1
            WHERE id = #{reservationId}
              AND round_id = #{roundId}
              AND buyer_id = #{buyerId}
              AND status = 'INVITED'
              AND invitation_deadline > #{now}
              AND version = #{version}
            """)
    int declineInvitation(
            @Param("reservationId") Long reservationId,
            @Param("roundId") Long roundId,
            @Param("buyerId") Long buyerId,
            @Param("now") LocalDateTime now,
            @Param("version") Integer version
    );

    // =================================================
    // 买家响应超时
    // =================================================

    @Update("""
            UPDATE product_reservations
            SET status = 'EXPIRED',
                queue_position = NULL,
                version = version + 1
            WHERE id = #{reservationId}
              AND round_id = #{roundId}
              AND status = 'INVITED'
              AND invitation_deadline <= #{now}
              AND version = #{version}
            """)
    int expireInvitation(
            @Param("reservationId") Long reservationId,
            @Param("roundId") Long roundId,
            @Param("now") LocalDateTime now,
            @Param("version") Integer version
    );

    // =================================================
    // 管理员取消指定买家的预约或邀请
    // =================================================

    @Update("""
            UPDATE product_reservations
            SET status = 'CANCELLED',
                cancelled_at = #{now},
                cancel_reason = #{reason},
                queue_position = NULL,
                version = version + 1
            WHERE id = #{reservationId}
              AND round_id = #{roundId}
              AND status IN ('ACTIVE', 'INVITED')
              AND version = #{version}
            """)
    int cancelMatchingReservation(
            @Param("reservationId") Long reservationId,
            @Param("roundId") Long roundId,
            @Param("reason") String reason,
            @Param("now") LocalDateTime now,
            @Param("version") Integer version
    );

    // =================================================
    // 匹配阶段候补排名调整
    // =================================================

    @Update("""
            UPDATE product_reservations
            SET queue_position = NULL,
                version = version + 1
            WHERE round_id = #{roundId}
              AND status IN ('ACTIVE', 'INVITED')
              AND queue_position IS NOT NULL
            """)
    int clearMatchingQueuePositions(
            @Param("roundId") Long roundId
    );

    @Update("""
            UPDATE product_reservations
            SET queue_position = #{queuePosition},
                version = version + 1
            WHERE id = #{reservationId}
              AND round_id = #{roundId}
              AND status IN ('ACTIVE', 'INVITED')
              AND queue_position IS NULL
            """)
    int updateMatchingQueuePosition(
            @Param("reservationId") Long reservationId,
            @Param("roundId") Long roundId,
            @Param("queuePosition") Integer queuePosition
    );

    @Update("""
            UPDATE reservation_rounds
            SET version = version + 1
            WHERE id = #{roundId}
              AND status = 'MATCHING'
              AND version = #{version}
            """)
    int advanceMatchingQueueVersion(
            @Param("roundId") Long roundId,
            @Param("version") Integer version
    );

    // =================================================
    // 匹配成功：关闭轮次
    // =================================================

    @Update("""
            UPDATE reservation_rounds
            SET status = 'COMPLETED',
                closed_at = #{now},
                close_reason = 'MATCH_ACCEPTED',
                version = version + 1
            WHERE id = #{roundId}
              AND status = 'MATCHING'
              AND matching_deadline > #{now}
              AND version = #{version}
            """)
    int completeMatchingRound(
            @Param("roundId") Long roundId,
            @Param("now") LocalDateTime now,
            @Param("version") Integer version
    );

    // =================================================
    // 匹配失败：关闭轮次
    // =================================================

    @Update("""
            UPDATE reservation_rounds
            SET status = 'CANCELLED',
                closed_at = #{now},
                close_reason = #{reason},
                version = version + 1
            WHERE id = #{roundId}
              AND status = 'MATCHING'
              AND version = #{version}
            """)
    int cancelMatchingRound(
            @Param("roundId") Long roundId,
            @Param("reason") String reason,
            @Param("now") LocalDateTime now,
            @Param("version") Integer version
    );

    // =================================================
    // 商品进入正式交易状态
    // =================================================

    @Update("""
            UPDATE products
            SET status = 'TRADING',
                version = version + 1
            WHERE id = #{productId}
              AND seller_id = #{sellerId}
              AND status = 'PUBLISHED'
              AND version = #{version}
            """)
    int markProductTrading(
            @Param("productId") Long productId,
            @Param("sellerId") Long sellerId,
            @Param("version") Integer version
    );

    // =================================================
    // Scheduler：查询卖家响应超时轮次
    // =================================================

    @Select("""
            SELECT id
            FROM reservation_rounds
            WHERE status IN ('OPEN', 'FROZEN')
              AND seller_response_deadline <= #{now}
            ORDER BY seller_response_deadline ASC, id ASC
            LIMIT #{limit}
            """)
    List<Long> findSellerExpiredRoundIds(
            @Param("now") LocalDateTime now,
            @Param("limit") int limit
    );

    // =================================================
    // Scheduler：查询买家响应超时轮次
    // =================================================

    @Select("""
            SELECT rr.id
            FROM reservation_rounds rr
            JOIN product_reservations pr
              ON pr.round_id = rr.id
            WHERE rr.status = 'MATCHING'
              AND pr.status = 'INVITED'
              AND pr.invitation_deadline <= #{now}
            ORDER BY pr.invitation_deadline ASC, rr.id ASC
            LIMIT #{limit}
            """)
    List<Long> findBuyerExpiredRoundIds(
            @Param("now") LocalDateTime now,
            @Param("limit") int limit
    );

    // =================================================
    // Scheduler：查询整体交易匹配超时轮次
    // =================================================

    @Select("""
            SELECT id
            FROM reservation_rounds
            WHERE status = 'MATCHING'
              AND matching_deadline <= #{now}
            ORDER BY matching_deadline ASC, id ASC
            LIMIT #{limit}
            """)
    List<Long> findMatchingExpiredRoundIds(
            @Param("now") LocalDateTime now,
            @Param("limit") int limit
    );
}
