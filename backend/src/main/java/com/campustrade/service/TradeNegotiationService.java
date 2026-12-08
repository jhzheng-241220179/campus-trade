package com.campustrade.service;

import com.campustrade.dto.TradeNegotiationResponse;
import com.campustrade.exception.ProductConflictException;
import com.campustrade.mapper.ProductMapper;
import com.campustrade.mapper.TradeMapper;
import com.campustrade.mapper.UserMapper;
import com.campustrade.model.Product;
import com.campustrade.model.Trade;
import com.campustrade.model.TradeStatus;
import com.campustrade.model.User;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

@Service
public class TradeNegotiationService {

    private static final String EXTENSION = "EXTENSION";
    private static final String CANCELLATION = "CANCELLATION";

    private static final long EXTENSION_HOURS = 48;

    private final UserMapper userMapper;
    private final ProductMapper productMapper;
    private final TradeMapper tradeMapper;
    private final Clock clock;

    private final TradeCancellationService cancellationService;

    public TradeNegotiationService(
            UserMapper userMapper,
            ProductMapper productMapper,
            TradeMapper tradeMapper,
            Clock clock,
            TradeCancellationService cancellationService
    ) {
        this.userMapper = userMapper;
        this.productMapper = productMapper;
        this.tradeMapper = tradeMapper;
        this.clock = clock;
        this.cancellationService = cancellationService;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TradeNegotiationResponse requestExtension(
            Long tradeId,
            Long userId
    ) {

        LockedTrade context =
                lockActiveTrade(tradeId, userId);

        Trade trade = context.trade();

        if (trade.getExtendedAt() != null) {

            throw new ProductConflictException(
                    "该交易已经使用过延期机会"
            );
        }

        return requestNegotiation(
                context,
                EXTENSION,
                userId
        );
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TradeNegotiationResponse acceptExtension(
            Long tradeId,
            Long userId,
            Integer requestVersion
    ) {

        validateRequestVersion(requestVersion);

        LockedTrade context =
                lockActiveTrade(tradeId, userId);

        Trade trade = context.trade();

        requirePendingRequest(
                trade,
                EXTENSION,
                requestVersion
        );

        requireResponder(trade, userId);

        if (trade.getExtendedAt() != null) {

            throw new ProductConflictException(
                    "该交易已经使用过延期机会"
            );
        }

        trade.setFulfillmentDeadline(
                trade.getFulfillmentDeadline()
                        .plusHours(EXTENSION_HOURS)
        );

        trade.setExtendedAt(context.now());
        trade.clearPendingRequest();

        return saveNegotiation(
                trade,
                context.now()
        );
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TradeNegotiationResponse rejectExtension(
            Long tradeId,
            Long userId,
            Integer requestVersion
    ) {

        return dismissNegotiation(
                tradeId,
                userId,
                requestVersion,
                EXTENSION,
                false
        );
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TradeNegotiationResponse withdrawExtension(
            Long tradeId,
            Long userId,
            Integer requestVersion
    ) {

        return dismissNegotiation(
                tradeId,
                userId,
                requestVersion,
                EXTENSION,
                true
        );
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TradeNegotiationResponse requestCancellation(
            Long tradeId,
            Long userId
    ) {

        LockedTrade context =
                lockActiveTrade(tradeId, userId);

        return requestNegotiation(
                context,
                CANCELLATION,
                userId
        );
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TradeNegotiationResponse acceptCancellation(
            Long tradeId,
            Long userId,
            Integer requestVersion
    ) {

        validateRequestVersion(requestVersion);

        LockedTrade context =
                lockActiveTrade(tradeId, userId);

        Trade trade = context.trade();

        requirePendingRequest(
                trade,
                CANCELLATION,
                requestVersion
        );

        requireResponder(trade, userId);

        cancellationService.cancelLockedTrade(
                trade,
                context.product(),
                "MUTUAL_AGREEMENT",
                null,
                context.now()
        );

        return TradeNegotiationResponse.from(
                trade,
                context.now()
        );
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TradeNegotiationResponse rejectCancellation(
            Long tradeId,
            Long userId,
            Integer requestVersion
    ) {

        return dismissNegotiation(
                tradeId,
                userId,
                requestVersion,
                CANCELLATION,
                false
        );
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TradeNegotiationResponse withdrawCancellation(
            Long tradeId,
            Long userId,
            Integer requestVersion
    ) {

        return dismissNegotiation(
                tradeId,
                userId,
                requestVersion,
                CANCELLATION,
                true
        );
    }

    private TradeNegotiationResponse requestNegotiation(
            LockedTrade context,
            String type,
            Long userId
    ) {

        Trade trade = context.trade();

        if (trade.getPendingRequestType() != null) {

            if (type.equals(
                    trade.getPendingRequestType()
            ) && userId.equals(
                    trade.getPendingRequestBy()
            )) {

                return TradeNegotiationResponse.from(
                        trade,
                        context.now()
                );
            }

            throw new ProductConflictException(
                    "当前交易存在待处理的协商申请"
            );
        }

        createPendingRequest(
                trade,
                type,
                userId,
                context.now()
        );

        return saveNegotiation(
                trade,
                context.now()
        );
    }

    private TradeNegotiationResponse dismissNegotiation(
            Long tradeId,
            Long userId,
            Integer requestVersion,
            String type,
            boolean withdraw
    ) {

        validateRequestVersion(requestVersion);

        LockedTrade context =
                lockActiveTrade(tradeId, userId);

        Trade trade = context.trade();

        requirePendingRequest(
                trade,
                type,
                requestVersion
        );

        if (withdraw) {

            requireRequester(trade, userId);

        } else {

            requireResponder(trade, userId);
        }

        trade.clearPendingRequest();

        return saveNegotiation(
                trade,
                context.now()
        );
    }

    private LockedTrade lockActiveTrade(
            Long tradeId,
            Long userId
    ) {

        if (tradeId == null || tradeId <= 0) {

            throw new IllegalArgumentException(
                    "交易ID必须大于0"
            );
        }

        if (userId == null || userId <= 0) {

            throw new AccessDeniedException(
                    "请先登录"
            );
        }

        Trade snapshot =
                tradeMapper.findById(tradeId);

        if (snapshot == null) {
            throw tradeNotFound();
        }

        requireParticipant(snapshot, userId);

        Long firstId = Math.min(
                snapshot.getSellerId(),
                snapshot.getBuyerId()
        );

        Long secondId = Math.max(
                snapshot.getSellerId(),
                snapshot.getBuyerId()
        );

        User first =
                userMapper.findByIdForUpdate(firstId);

        User second =
                userMapper.findByIdForUpdate(secondId);

        requireActiveAccount(first);
        requireActiveAccount(second);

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

        requireParticipant(trade, userId);

        requireSameAssociation(
                snapshot,
                trade,
                product
        );

        if (trade.getStatus() != TradeStatus.IN_PROGRESS) {

            throw new ProductConflictException(
                    "当前交易已经结束"
            );
        }

        if (!"TRADING".equals(product.getStatus())) {

            throw new IllegalStateException(
                    "正式交易与商品状态不一致"
            );
        }

        LocalDateTime now =
                LocalDateTime.now(clock)
                        .truncatedTo(ChronoUnit.MILLIS);

        if (trade.getFulfillmentDeadline() == null) {

            throw new IllegalStateException(
                    "正式交易履约期限不存在"
            );
        }

        if (!now.isBefore(
                trade.getFulfillmentDeadline()
        )) {

            throw new ProductConflictException(
                    "交易履约期限已到"
            );
        }

        return new LockedTrade(
                trade,
                product,
                now
        );
    }

    private void createPendingRequest(
            Trade trade,
            String type,
            Long userId,
            LocalDateTime now
    ) {

        int requestVersion =
                Math.incrementExact(trade.getVersion());

        trade.setPendingRequestType(type);
        trade.setPendingRequestBy(userId);
        trade.setPendingRequestedAt(now);
        trade.setPendingRequestVersion(requestVersion);
    }

    private void validateRequestVersion(
            Integer requestVersion
    ) {

        if (requestVersion == null || requestVersion <= 0) {

            throw new IllegalArgumentException(
                    "协商申请版本必须大于0"
            );
        }
    }

    private void requirePendingRequest(
            Trade trade,
            String type,
            Integer requestVersion
    ) {

        if (!type.equals(
                trade.getPendingRequestType()
        ) || !requestVersion.equals(
                trade.getPendingRequestVersion()
        )) {

            throw new ProductConflictException(
                    "协商申请不存在或已经发生变化"
            );
        }
    }

    private void requireResponder(
            Trade trade,
            Long userId
    ) {

        if (userId.equals(
                trade.getPendingRequestBy()
        )) {

            throw new AccessDeniedException(
                    "申请人不能处理自己的申请"
            );
        }
    }

    private void requireRequester(
            Trade trade,
            Long userId
    ) {

        if (!userId.equals(
                trade.getPendingRequestBy()
        )) {

            throw new AccessDeniedException(
                    "只有申请人可以撤回申请"
            );
        }
    }

    private void requireParticipant(
            Trade trade,
            Long userId
    ) {

        if (!userId.equals(trade.getSellerId())
                && !userId.equals(trade.getBuyerId())) {

            throw new AccessDeniedException(
                    "无权操作该正式交易"
            );
        }
    }

    private void requireActiveAccount(
            User account
    ) {

        if (account == null
                || !"ACTIVE".equals(account.getStatus())
                || !Boolean.TRUE.equals(
                        account.getEmailVerified()
                )) {

            throw new AccessDeniedException(
                    "交易参与者账户当前不可用"
            );
        }
    }

    private void requireSameAssociation(
            Trade snapshot,
            Trade trade,
            Product product
    ) {

        boolean valid =
                snapshot.getId().equals(trade.getId())
                && snapshot.getProductId().equals(
                        trade.getProductId()
                )
                && snapshot.getSellerId().equals(
                        trade.getSellerId()
                )
                && snapshot.getBuyerId().equals(
                        trade.getBuyerId()
                )
                && product.getId().equals(
                        trade.getProductId()
                )
                && product.getSellerId().equals(
                        trade.getSellerId()
                );

        if (!valid) {

            throw new IllegalStateException(
                    "正式交易关联关系异常"
            );
        }
    }

    private TradeNegotiationResponse saveNegotiation(
            Trade trade,
            LocalDateTime now
    ) {

        int nextVersion =
                Math.incrementExact(trade.getVersion());

        int updated =
                tradeMapper.updateNegotiation(trade);

        if (updated != 1) {

            throw new ProductConflictException(
                    "交易协商信息更新失败"
            );
        }

        trade.setVersion(nextVersion);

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

    private record LockedTrade(
            Trade trade,
            Product product,
            LocalDateTime now
    ) {
    }
}