
package com.campustrade.service;

import com.campustrade.config.ReservationProperties;
import com.campustrade.dto.TradeMatchingResponse;
import com.campustrade.exception.ProductConflictException;
import com.campustrade.exception.ProductNotFoundException;
import com.campustrade.mapper.ProductMapper;
import com.campustrade.mapper.ProductReservationMapper;
import com.campustrade.mapper.ReservationQueueMapper;
import com.campustrade.mapper.ReservationRoundMapper;
import com.campustrade.mapper.UserMapper;
import com.campustrade.model.Product;
import com.campustrade.model.ProductReservation;
import com.campustrade.model.ReservationRound;
import com.campustrade.model.ReservationRoundStatus;
import com.campustrade.model.ReservationStatus;
import com.campustrade.model.User;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

@Service
public class TradeMatchingService {

    private final ProductMapper productMapper;
    private final UserMapper userMapper;
    private final ReservationRoundMapper roundMapper;
    private final ProductReservationMapper reservationMapper;
    private final ReservationQueueMapper queueMapper;
    private final ReservationDrawService drawService;
    private final ReservationProperties properties;
    private final Clock clock;

    public TradeMatchingService(
            ProductMapper productMapper,
            UserMapper userMapper,
            ReservationRoundMapper roundMapper,
            ProductReservationMapper reservationMapper,
            ReservationQueueMapper queueMapper,
            ReservationDrawService drawService,
            ReservationProperties properties,
            Clock clock
    ) {
        this.productMapper = productMapper;
        this.userMapper = userMapper;
        this.roundMapper = roundMapper;
        this.reservationMapper = reservationMapper;
        this.queueMapper = queueMapper;
        this.drawService = drawService;
        this.properties = properties;
        this.clock = clock;
    }

    // =================================================
    // 卖家发起交易匹配
    // =================================================

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TradeMatchingResponse startMatching(
            Long productId,
            Long sellerId,
            Long roundId
    ) {
        if (roundId == null || roundId <= 0) {
            throw new IllegalArgumentException(
                    "预约轮次ID必须大于0"
            );
        }

        // 1. 锁定卖家账户及商品，校验操作权限。
        Product product = lockSellerAndProduct(
                productId,
                sellerId
        );

        // 2. 锁定当前有效预约轮次。
        ReservationRound round =
                roundMapper.findActiveByProductIdForUpdate(
                        productId
                );

        if (round == null) {
            throw new ProductConflictException(
                    "当前商品不存在有效预约轮次"
            );
        }

        // 防止旧轮次请求误操作新轮次。
        if (!roundId.equals(round.getId())) {
            throw new ProductConflictException(
                    "预约轮次已发生变化，请刷新页面"
            );
        }

        // 3. 校验轮次状态。
        requireMatchableRound(round);

        // 获得轮次锁之后再获取当前时间。
        LocalDateTime now = now();

        requireSellerDeadline(round, now);

        // 4. 如果首次抽签已经到期，则补做首次抽签。
        ensureFirstDraw(round, now);

        // 5. 按当前候补排名查询并锁定预约记录。
        List<ProductReservation> queue =
                queueMapper.findActiveQueueForUpdate(
                        round.getId()
                );

        if (queue.isEmpty()) {
            throw new ProductConflictException(
                    "当前轮次不存在有效候选买家"
            );
        }

        ProductReservation candidate = queue.getFirst();

        if (!Integer.valueOf(1).equals(
                candidate.getQueuePosition()
        )) {
            throw new IllegalStateException(
                    "候补队列排名异常"
            );
        }

        // 6. 再次读取时间，检查最终响应期限。
        LocalDateTime invitationTime = now();

        requireSellerDeadline(round, invitationTime);

        // 如果加锁期间跨过优先期边界，
        // 回滚本次操作，由卖家重新发起请求。
        if (round.getStatus() == ReservationRoundStatus.OPEN
                && round.getDrawVersion() == 0
                && !invitationTime.isBefore(
                        round.getPriorityEndsAt()
                )) {
            throw new ProductConflictException(
                    "预约阶段已发生变化，请重新发起邀请"
            );
        }

        // 7. 计算匹配期限和买家响应期限。
        LocalDateTime matchingDeadline =
                invitationTime.plus(
                        properties.getMatchingPeriod()
                );

        LocalDateTime invitationDeadline =
                calculateInvitationDeadline(
                        invitationTime,
                        matchingDeadline
                );

        if (!invitationDeadline.isAfter(invitationTime)) {
            throw new IllegalStateException(
                    "交易邀请期限配置无效"
            );
        }

        LocalDateTime frozenAt =
                round.getFrozenAt() == null
                        ? invitationTime
                        : round.getFrozenAt();

        // 8. 将预约轮次转换为 MATCHING。
        int roundRows = roundMapper.startMatching(
                round.getId(),
                invitationTime,
                matchingDeadline,
                round.getVersion()
        );

        if (roundRows != 1) {
            throw new ProductConflictException(
                    "交易匹配启动失败，轮次状态已发生变化"
            );
        }

        // 9. 将第一候选买家转换为 INVITED。
        int reservationRows = reservationMapper.invite(
                candidate.getId(),
                round.getId(),
                invitationTime,
                invitationDeadline,
                candidate.getVersion()
        );

        if (reservationRows != 1) {
            throw new ProductConflictException(
                    "交易邀请创建失败，预约状态已发生变化"
            );
        }

        // 10. 返回交易邀请信息。
        return new TradeMatchingResponse(
                product.getId(),
                round.getId(),
                ReservationRoundStatus.MATCHING,
                candidate.getId(),
                candidate.getBuyerId(),
                ReservationStatus.INVITED,
                candidate.getQueuePosition(),
                frozenAt,
                invitationTime,
                matchingDeadline,
                invitationTime,
                invitationDeadline,
                invitationTime
        );
    }

    // =================================================
    // 锁定卖家账户及商品
    // =================================================

    private Product lockSellerAndProduct(
            Long productId,
            Long sellerId
    ) {
        if (sellerId == null) {
            throw new AccessDeniedException(
                    "请先登录"
            );
        }

        User seller =
                userMapper.findByIdForUpdate(sellerId);

        if (seller == null
                || !"ACTIVE".equals(seller.getStatus())
                || !Boolean.TRUE.equals(
                        seller.getEmailVerified()
                )) {
            throw new AccessDeniedException(
                    "当前账户不可进行交易"
            );
        }

        Product product =
                productMapper.findByIdForUpdate(productId);

        if (product == null) {
            throw new ProductNotFoundException(
                    productId
            );
        }

        if (!sellerId.equals(product.getSellerId())) {
            throw new AccessDeniedException(
                    "只有商品卖家可以发起交易邀请"
            );
        }

        if (!"PUBLISHED".equals(product.getStatus())) {
            throw new ProductConflictException(
                    "当前商品状态不允许发起交易邀请"
            );
        }

        return product;
    }

    // =================================================
    // 预约轮次状态检查
    // =================================================

    private void requireMatchableRound(
            ReservationRound round
    ) {
        if (round.getStatus()
                == ReservationRoundStatus.MATCHING) {
            throw new ProductConflictException(
                    "当前轮次已进入交易匹配阶段"
            );
        }

        if (round.getStatus()
                    != ReservationRoundStatus.OPEN
                && round.getStatus()
                    != ReservationRoundStatus.FROZEN) {
            throw new ProductConflictException(
                    "当前预约轮次不允许发起交易邀请"
            );
        }
    }

    // =================================================
    // 卖家响应期限检查
    // =================================================

    private void requireSellerDeadline(
            ReservationRound round,
            LocalDateTime now
    ) {
        if (!now.isBefore(
                round.getSellerResponseDeadline()
        )) {
            throw new ProductConflictException(
                    "当前轮次已超过卖家响应期限"
            );
        }
    }

    // =================================================
    // 补偿首次随机抽签
    // =================================================

    private void ensureFirstDraw(
            ReservationRound round,
            LocalDateTime now
    ) {
        if (round.getStatus()
                != ReservationRoundStatus.OPEN) {
            return;
        }

        if (round.getDrawVersion() != 0) {
            return;
        }

        if (now.isBefore(
                round.getPriorityEndsAt()
        )) {
            return;
        }

        boolean drawn = drawService.drawAfterPriority(
                round,
                now
        );

        if (!drawn) {
            throw new ProductConflictException(
                    "首次随机抽签未能完成"
            );
        }
    }

    // =================================================
    // 计算买家邀请响应期限
    // =================================================

    private LocalDateTime calculateInvitationDeadline(
            LocalDateTime invitedAt,
            LocalDateTime matchingDeadline
    ) {
        LocalDateTime buyerDeadline =
                invitedAt.plus(
                        properties.getBuyerResponsePeriod()
                );

        return buyerDeadline.isBefore(matchingDeadline)
                ? buyerDeadline
                : matchingDeadline;
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock)
                .truncatedTo(ChronoUnit.MILLIS);
    }
}
