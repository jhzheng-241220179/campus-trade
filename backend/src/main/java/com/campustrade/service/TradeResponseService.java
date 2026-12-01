package com.campustrade.service;

import com.campustrade.config.ReservationProperties;
import com.campustrade.dto.TradeDecisionResponse;
import com.campustrade.exception.ProductConflictException;
import com.campustrade.exception.ProductNotFoundException;
import com.campustrade.mapper.*;
import com.campustrade.model.*;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

@Service
public class TradeResponseService {

    private final UserMapper userMapper;
    private final ProductMapper productMapper;
    private final ReservationRoundMapper roundMapper;
    private final ProductReservationMapper reservationMapper;
    private final TradeMatchingMapper matchingMapper;
    private final TradeMapper tradeMapper;
    private final ReservationProperties properties;
    private final Clock clock;

    public TradeResponseService(
            UserMapper userMapper,
            ProductMapper productMapper,
            ReservationRoundMapper roundMapper,
            ProductReservationMapper reservationMapper,
            TradeMatchingMapper matchingMapper,
            TradeMapper tradeMapper,
            ReservationProperties properties,
            Clock clock
    ) {
        this.userMapper = userMapper;
        this.productMapper = productMapper;
        this.roundMapper = roundMapper;
        this.reservationMapper = reservationMapper;
        this.matchingMapper = matchingMapper;
        this.tradeMapper = tradeMapper;
        this.properties = properties;
        this.clock = clock;
    }

    // =================================================
    // 买家接受交易邀请
    // =================================================

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TradeDecisionResponse acceptInvitation(
            Long productId,
            Long roundId,
            Long reservationId,
            Long buyerId
    ) {
        ResponseContext context = lockResponseContext(
                productId,
                roundId,
                reservationId,
                buyerId
        );

        Product product = context.product();
        ReservationRound round = context.round();
        ProductReservation invitation = context.invitation();

        LocalDateTime now = now();

        requireValidDeadline(round, invitation, now);

        LocalDateTime fulfillmentDeadline =
                now.plus(properties.getFulfillmentPeriod());

        if (!fulfillmentDeadline.isAfter(now)) {
            throw new IllegalStateException(
                    "交易履约期限配置无效"
            );
        }

        // 1. 当前买家接受邀请。
        requireOneRow(
                matchingMapper.acceptInvitation(
                        invitation.getId(),
                        round.getId(),
                        buyerId,
                        now,
                        invitation.getVersion()
                ),
                "接受邀请失败"
        );

        // 2. 取消其他仍然有效的候补预约。
        reservationMapper.cancelAllActiveByRoundId(
                round.getId(),
                "MATCH_ACCEPTED",
                now
        );

        // 3. 当前预约轮次匹配成功。
        requireOneRow(
                matchingMapper.completeMatchingRound(
                        round.getId(),
                        now,
                        round.getVersion()
                ),
                "预约轮次关闭失败"
        );

        // 4. 商品进入正式交易状态。
        requireOneRow(
                matchingMapper.markProductTrading(
                        product.getId(),
                        product.getSellerId(),
                        product.getVersion()
                ),
                "商品交易状态更新失败"
        );

        // 5. 创建正式交易记录。
        Trade trade = new Trade();

        trade.setProductId(product.getId());
        trade.setRoundId(round.getId());
        trade.setReservationId(invitation.getId());
        trade.setSellerId(product.getSellerId());
        trade.setBuyerId(buyerId);
        trade.setPrice(product.getPrice());
        trade.setStatus(TradeStatus.IN_PROGRESS);
        trade.setFulfillmentDeadline(fulfillmentDeadline);
        trade.setCreatedAt(now);
        trade.setVersion(0);

        requireOneRow(
                tradeMapper.insert(trade),
                "正式交易创建失败"
        );

        if (trade.getId() == null) {
            throw new IllegalStateException(
                    "正式交易主键获取失败"
            );
        }

        return new TradeDecisionResponse(
                product.getId(),
                round.getId(),
                invitation.getId(),
                ReservationStatus.ACCEPTED,
                ReservationRoundStatus.COMPLETED,
                trade.getId(),
                null,
                null,
                round.getMatchingDeadline(),
                fulfillmentDeadline,
                now
        );
    }

    // =================================================
    // 买家拒绝交易邀请
    // =================================================

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TradeDecisionResponse declineInvitation(
            Long productId,
            Long roundId,
            Long reservationId,
            Long buyerId
    ) {
        ResponseContext context = lockResponseContext(
                productId,
                roundId,
                reservationId,
                buyerId
        );

        ReservationRound round = context.round();
        ProductReservation invitation = context.invitation();

        LocalDateTime now = now();

        requireValidDeadline(round, invitation, now);

        // 1. 当前买家拒绝邀请，并释放原有排名。
        requireOneRow(
                matchingMapper.declineInvitation(
                        invitation.getId(),
                        round.getId(),
                        buyerId,
                        now,
                        invitation.getVersion()
                ),
                "拒绝邀请失败"
        );

        // 2. 自动处理剩余候补。
        AdvanceResult result = advanceMatchingQueue(round);

        return new TradeDecisionResponse(
                productId,
                round.getId(),
                invitation.getId(),
                ReservationStatus.DECLINED,
                result.roundStatus(),
                null,
                result.nextReservationId(),
                result.nextInvitationDeadline(),
                round.getMatchingDeadline(),
                null,
                now()
        );
    }

    // =================================================
    // Scheduler：处理预约及交易匹配超时
    // =================================================

    @Transactional(
            propagation = Propagation.REQUIRES_NEW,
            isolation = Isolation.READ_COMMITTED
    )
    public void processExpiredRound(Long roundId) {

        // 1. 普通查询，仅用于定位关联商品。
        ReservationRound snapshot =
                roundMapper.findById(roundId);

        if (snapshot == null) {
            return;
        }

        // 2. 按照商品 -> 轮次的顺序获取行锁。
        Product product =
                productMapper.findByIdForUpdate(
                        snapshot.getProductId()
                );

        if (product == null) {
            return;
        }

        ReservationRound round =
                roundMapper.findByIdForUpdate(roundId);

        if (round == null) {
            return;
        }

        // 3. 校验关联关系。
        if (!product.getId().equals(round.getProductId())) {
            throw new IllegalStateException(
                    "预约轮次与商品关联异常"
            );
        }

        // 获取锁之后重新读取当前时间。
        LocalDateTime now = now();

        // =================================================
        // 情况一：卖家响应超时
        // =================================================

        if (round.getStatus() == ReservationRoundStatus.OPEN
                || round.getStatus()
                == ReservationRoundStatus.FROZEN) {

            if (now.isBefore(
                    round.getSellerResponseDeadline()
            )) {
                return;
            }

            reservationMapper.cancelAllActiveByRoundId(
                    round.getId(),
                    "SELLER_TIMEOUT",
                    now
            );

            requireOneRow(
                    roundMapper.cancel(
                            round.getId(),
                            "SELLER_TIMEOUT",
                            now,
                            round.getVersion()
                    ),
                    "卖家响应超时轮次关闭失败"
            );

            return;
        }

        // 已经结束的轮次无需重复处理。
        if (round.getStatus()
                != ReservationRoundStatus.MATCHING) {
            return;
        }

        if (round.getMatchingDeadline() == null) {
            throw new IllegalStateException(
                    "交易匹配截止时间异常"
            );
        }

        // 4. 锁定当前受邀买家。
        ProductReservation invitation =
                matchingMapper.findInvitedForUpdate(
                        round.getId()
                );

        // 获取预约锁后再次读取当前时间。
        now = now();

        // =================================================
        // 情况二：整体匹配超时
        // =================================================

        if (!now.isBefore(round.getMatchingDeadline())) {

            // 当前邀请也已到期时，记录为 EXPIRED。
            if (invitation != null
                    && invitation.getInvitationDeadline() != null
                    && !now.isBefore(
                            invitation.getInvitationDeadline()
                    )) {

                requireOneRow(
                        matchingMapper.expireInvitation(
                                invitation.getId(),
                                round.getId(),
                                now,
                                invitation.getVersion()
                        ),
                        "交易邀请超时状态更新失败"
                );
            }

            // 整体期限结束后不再进行候补递补。
            closeMatching(
                    round,
                    "MATCHING_TIMEOUT",
                    now
            );

            return;
        }

        // =================================================
        // 情况三：单个买家响应超时
        // =================================================

        if (invitation == null) {
            throw new IllegalStateException(
                    "匹配轮次不存在有效交易邀请"
            );
        }

        if (invitation.getInvitationDeadline() == null) {
            throw new IllegalStateException(
                    "买家邀请截止时间异常"
            );
        }

        // 买家仍处于有效响应期。
        if (now.isBefore(
                invitation.getInvitationDeadline()
        )) {
            return;
        }

        // 当前买家超时退出候补队列。
        requireOneRow(
                matchingMapper.expireInvitation(
                        invitation.getId(),
                        round.getId(),
                        now,
                        invitation.getVersion()
                ),
                "买家响应超时处理失败"
        );

        // 自动邀请下一位候选者，
        // 或在没有剩余候选人时关闭轮次。
        advanceMatchingQueue(round);
    }

    // =================================================
    // 候补自动递补
    // 调用者必须已经开启事务并持有必要的轮次锁
    // =================================================

    private AdvanceResult advanceMatchingQueue(
            ReservationRound round
    ) {
        // 1. 按原排名锁定剩余有效候补。
        List<ProductReservation> queue =
                matchingMapper.findMatchingQueueForUpdate(
                        round.getId()
                );

        LocalDateTime now = now();

        // 2. 整体匹配期限已结束。
        if (!now.isBefore(round.getMatchingDeadline())) {
            return closeMatching(
                    round,
                    "MATCHING_TIMEOUT",
                    now
            );
        }

        // 3. 没有剩余候补。
        if (queue.isEmpty()) {
            return closeMatching(
                    round,
                    "NO_CANDIDATES",
                    now
            );
        }

        // 当前邀请应当已经被拒绝或结束。
        for (ProductReservation reservation : queue) {
            if (reservation.getStatus()
                    != ReservationStatus.ACTIVE) {
                throw new IllegalStateException(
                        "候补队列仍存在未结束的邀请"
                );
            }

            if (reservation.getQueuePosition() == null) {
                throw new IllegalStateException(
                        "冻结候补队列存在无排名记录"
                );
            }
        }

        // 4-6. 保持原有相对顺序，重新编号。
        compactMatchingQueue(round, queue);

        // 7. 重新查询，取得更新后的预约版本号。
        List<ProductReservation> refreshedQueue =
                matchingMapper.findMatchingQueueForUpdate(
                        round.getId()
                );

        if (refreshedQueue.isEmpty()) {
            throw new IllegalStateException(
                    "候补队列重新查询结果异常"
            );
        }

        ProductReservation next =
                refreshedQueue.getFirst();

        if (!Integer.valueOf(1).equals(
                next.getQueuePosition()
        )) {
            throw new IllegalStateException(
                    "第一候选买家排名异常"
            );
        }

        // 8. 创建邀请前再次检查整体匹配期限。
        LocalDateTime invitedAt = now();

        if (!invitedAt.isBefore(
                round.getMatchingDeadline()
        )) {
            return closeMatching(
                    round,
                    "MATCHING_TIMEOUT",
                    invitedAt
            );
        }

        LocalDateTime buyerDeadline =
                invitedAt.plus(
                        properties.getBuyerResponsePeriod()
                );

        LocalDateTime invitationDeadline =
                buyerDeadline.isBefore(
                        round.getMatchingDeadline()
                )
                        ? buyerDeadline
                        : round.getMatchingDeadline();

        if (!invitationDeadline.isAfter(invitedAt)) {
            throw new IllegalStateException(
                    "买家响应期限配置无效"
            );
        }

        // 9. 向新的第一候选买家发出邀请。
        requireOneRow(
                reservationMapper.invite(
                        next.getId(),
                        round.getId(),
                        invitedAt,
                        invitationDeadline,
                        next.getVersion()
                ),
                "候补交易邀请创建失败"
        );

        return new AdvanceResult(
                ReservationRoundStatus.MATCHING,
                next.getId(),
                invitationDeadline
        );
    }

    // =================================================
    // 匹配失败：关闭当前轮次
    // =================================================

    private AdvanceResult closeMatching(
            ReservationRound round,
            String reason,
            LocalDateTime now
    ) {
        reservationMapper.cancelAllActiveByRoundId(
                round.getId(),
                reason,
                now
        );

        requireOneRow(
                matchingMapper.cancelMatchingRound(
                        round.getId(),
                        reason,
                        now,
                        round.getVersion()
                ),
                "交易匹配轮次关闭失败"
        );

        return new AdvanceResult(
                ReservationRoundStatus.CANCELLED,
                null,
                null
        );
    }

    // =================================================
    // 获取买家响应所需的锁和业务数据
    // =================================================

    private ResponseContext lockResponseContext(
            Long productId,
            Long roundId,
            Long reservationId,
            Long buyerId
    ) {
        requirePositiveId(productId);
        requirePositiveId(roundId);
        requirePositiveId(reservationId);

        if (buyerId == null) {
            throw new AccessDeniedException("请先登录");
        }

        // 1. 普通查询定位卖家。
        Product snapshot =
                productMapper.findById(productId);

        if (snapshot == null) {
            throw new ProductNotFoundException(productId);
        }

        Long sellerId = snapshot.getSellerId();

        if (buyerId.equals(sellerId)) {
            throw new ProductConflictException(
                    "不能与自己进行交易"
            );
        }

        // 按用户 ID 升序锁定买卖双方账户。
        Long firstId = Math.min(buyerId, sellerId);
        Long secondId = Math.max(buyerId, sellerId);

        User first = userMapper.findByIdForUpdate(firstId);
        User second = userMapper.findByIdForUpdate(secondId);

        User buyer = buyerId.equals(firstId)
                ? first : second;

        User seller = sellerId.equals(firstId)
                ? first : second;

        requireActiveAccount(
                buyer,
                "当前账户不可响应交易邀请"
        );

        requireActiveAccount(
                seller,
                "卖家账户当前不可交易"
        );

        // 2. 锁定商品并重新校验状态。
        Product product =
                productMapper.findByIdForUpdate(productId);

        if (product == null) {
            throw new ProductNotFoundException(productId);
        }

        if (!sellerId.equals(product.getSellerId())) {
            throw new ProductConflictException(
                    "商品所属用户已发生变化"
            );
        }

        if (!"PUBLISHED".equals(product.getStatus())) {
            throw new ProductConflictException(
                    "当前商品状态不允许响应邀请"
            );
        }

        // 3. 锁定当前有效预约轮次。
        ReservationRound round =
                roundMapper.findActiveByProductIdForUpdate(
                        productId
                );

        if (round == null
                || !roundId.equals(round.getId())) {
            throw new ProductConflictException(
                    "预约轮次已发生变化"
            );
        }

        if (round.getStatus()
                != ReservationRoundStatus.MATCHING) {
            throw new ProductConflictException(
                    "当前轮次不处于交易匹配阶段"
            );
        }

        // 4. 锁定当前买家自己的预约记录。
        ProductReservation invitation =
                reservationMapper.findByRoundAndBuyerForUpdate(
                        round.getId(),
                        buyerId
                );

        if (invitation == null) {
            throw new AccessDeniedException(
                    "无权响应当前交易邀请"
            );
        }

        if (!reservationId.equals(invitation.getId())) {
            throw new AccessDeniedException(
                    "预约记录与当前用户不匹配"
            );
        }

        if (invitation.getStatus()
                != ReservationStatus.INVITED) {
            throw new ProductConflictException(
                    "当前预约不存在有效交易邀请"
            );
        }

        return new ResponseContext(
                product,
                round,
                invitation
        );
    }

    // =================================================
    // 校验买家及整体匹配期限
    // =================================================

    private void requireValidDeadline(
            ReservationRound round,
            ProductReservation invitation,
            LocalDateTime now
    ) {
        if (round.getMatchingDeadline() == null
                || invitation.getInvitationDeadline() == null) {
            throw new IllegalStateException(
                    "交易匹配期限数据异常"
            );
        }

        if (!now.isBefore(round.getMatchingDeadline())) {
            throw new ProductConflictException(
                    "整体交易匹配期限已结束"
            );
        }

        if (!now.isBefore(
                invitation.getInvitationDeadline()
        )) {
            throw new ProductConflictException(
                    "当前交易邀请已超时"
            );
        }
    }

    // =================================================
    // 匹配阶段公共排名调整方法
    // =================================================

    private void compactMatchingQueue(
            ReservationRound round,
            List<ProductReservation> queue
    ) {
        if (queue.isEmpty()) {
            return;
        }

        for (ProductReservation reservation : queue) {
            if (reservation.getQueuePosition() == null) {
                throw new IllegalStateException(
                        "冻结候补队列存在无排名记录"
                );
            }
        }

        // 清空原有排名，避免唯一索引冲突。
        int cleared =
                matchingMapper.clearMatchingQueuePositions(
                        round.getId()
                );

        if (cleared != queue.size()) {
            throw new IllegalStateException(
                    "候补排名清理数量异常"
            );
        }

        // 保持原有顺序，重新编号。
        for (int i = 0; i < queue.size(); i++) {

            ProductReservation reservation = queue.get(i);

            requireOneRow(
                    matchingMapper.updateMatchingQueuePosition(
                            reservation.getId(),
                            round.getId(),
                            i + 1
                    ),
                    "候补排名更新失败"
            );
        }

        // 更新业务版本，不改变抽签版本。
        requireOneRow(
                matchingMapper.advanceMatchingQueueVersion(
                        round.getId(),
                        round.getVersion()
                ),
                "候补队列版本更新失败"
        );

        round.setVersion(round.getVersion() + 1);
    }

    // =================================================
    // 账户状态校验
    // =================================================

    private void requireActiveAccount(
            User account,
            String message
    ) {
        if (account == null
                || !"ACTIVE".equals(account.getStatus())
                || !Boolean.TRUE.equals(
                        account.getEmailVerified()
                )) {
            throw new AccessDeniedException(message);
        }
    }

    // =================================================
    // 管理员治理：取消整个匹配轮次
    // =================================================

    @Transactional(propagation = Propagation.MANDATORY)
    public void cancelMatchingForGovernance(
            ReservationRound round,
            String reason,
            LocalDateTime now
    ) {
        if (round.getStatus()
                != ReservationRoundStatus.MATCHING) {
            throw new ProductConflictException(
                    "当前轮次不处于交易匹配阶段"
            );
        }

        closeMatching(round, reason, now);
    }

    // =================================================
    // 管理员治理：移除被封禁的买家
    // =================================================

    @Transactional(propagation = Propagation.MANDATORY)
    public void cancelMatchingBuyer(
            ReservationRound round,
            Long buyerId
    ) {
        if (round.getStatus()
                != ReservationRoundStatus.MATCHING) {
            return;
        }

        ProductReservation reservation =
                reservationMapper.findByRoundAndBuyerForUpdate(
                        round.getId(),
                        buyerId
                );

        if (reservation == null) {
            return;
        }

        ReservationStatus oldStatus =
                reservation.getStatus();

        if (oldStatus != ReservationStatus.ACTIVE
                && oldStatus != ReservationStatus.INVITED) {
            return;
        }

        LocalDateTime now = now();

        // 取消被封禁买家的预约或邀请。
        requireOneRow(
                matchingMapper.cancelMatchingReservation(
                        reservation.getId(),
                        round.getId(),
                        "BUYER_BANNED",
                        now,
                        reservation.getVersion()
                ),
                "被封禁买家的预约取消失败"
        );

        // 当前受邀买家被封禁，自动递补。
        if (oldStatus == ReservationStatus.INVITED) {

            advanceMatchingQueue(round);

            return;
        }

        // 普通候补买家被封禁，仅调整剩余排名。
        List<ProductReservation> queue =
                matchingMapper.findMatchingQueueForUpdate(
                        round.getId()
                );

        if (queue.isEmpty()) {

            closeMatching(
                    round,
                    "NO_CANDIDATES",
                    now
            );

            return;
        }

        if (queue.getFirst().getStatus()
                != ReservationStatus.INVITED) {
            throw new IllegalStateException(
                    "匹配队列不存在有效受邀买家"
            );
        }

        compactMatchingQueue(round, queue);
    }

    // =================================================
    // 通用辅助方法
    // =================================================

    private void requirePositiveId(Long id) {
        if (id == null || id <= 0) {
            throw new IllegalArgumentException(
                    "资源ID必须大于0"
            );
        }
    }

    private void requireOneRow(
            int affectedRows,
            String message
    ) {
        if (affectedRows != 1) {
            throw new ProductConflictException(message);
        }
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock)
                .truncatedTo(ChronoUnit.MILLIS);
    }

    // =================================================
    // 内部业务数据对象
    // =================================================

    private record ResponseContext(
            Product product,
            ReservationRound round,
            ProductReservation invitation
    ) {
    }

    private record AdvanceResult(
            ReservationRoundStatus roundStatus,
            Long nextReservationId,
            LocalDateTime nextInvitationDeadline
    ) {
    }
}