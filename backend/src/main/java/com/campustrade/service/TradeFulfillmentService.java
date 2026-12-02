package com.campustrade.service;

import com.campustrade.dto.TradeConfirmationResponse;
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
public class TradeFulfillmentService {

    private final UserMapper userMapper;
    private final ProductMapper productMapper;
    private final TradeMapper tradeMapper;
    private final Clock clock;

    public TradeFulfillmentService(
            UserMapper userMapper,
            ProductMapper productMapper,
            TradeMapper tradeMapper,
            Clock clock
    ) {
        this.userMapper = userMapper;
        this.productMapper = productMapper;
        this.tradeMapper = tradeMapper;
        this.clock = clock;
    }

    // =================================================
    // 买卖双方确认履约
    // =================================================

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TradeConfirmationResponse confirmFulfillment(
            Long tradeId,
            Long userId
    ) {

        validateRequest(tradeId, userId);

        // 1. 普通查询，用于确定交易关联关系。
        Trade snapshot = tradeMapper.findById(tradeId);

        if (snapshot == null) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "正式交易不存在"
            );
        }

        requireParticipant(snapshot, userId);

        Long sellerId = snapshot.getSellerId();
        Long buyerId = snapshot.getBuyerId();

        // 2. 按照用户ID升序获取账户行锁。
        Long firstId = Math.min(sellerId, buyerId);
        Long secondId = Math.max(sellerId, buyerId);

        User first = userMapper.findByIdForUpdate(
                firstId
        );

        User second = userMapper.findByIdForUpdate(
                secondId
        );

        User currentAccount =
                userId.equals(firstId)
                        ? first
                        : second;

        User counterpartyAccount =
                userId.equals(firstId)
                        ? second
                        : first;

        requireActiveAccount(currentAccount);

        // 3. 锁定商品。
        Product product =
                productMapper.findByIdForUpdate(
                        snapshot.getProductId()
                );

        if (product == null) {
            throw new IllegalStateException(
                    "正式交易关联商品不存在"
            );
        }

        // 4. 锁定交易并重新读取最新状态。
        Trade trade =
                tradeMapper.findByIdForUpdate(tradeId);

        if (trade == null) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "正式交易不存在"
            );
        }

        requireParticipant(trade, userId);

        requireSameAssociation(
                snapshot,
                trade,
                product
        );

        // 所有必要的锁取得之后再读取时间。
        LocalDateTime now = now();

        // 5. 已完成交易的幂等重试。
        if (trade.getStatus() == TradeStatus.COMPLETED) {

            if (!"SOLD".equals(product.getStatus())
                    || trade.getSellerConfirmedAt() == null
                    || trade.getBuyerConfirmedAt() == null
                    || trade.getCompletedAt() == null) {

                throw new IllegalStateException(
                        "已完成交易的数据状态异常"
                );
            }

            return TradeConfirmationResponse.from(
                    trade,
                    now
            );
        }

        // 6. 已取消交易不能继续确认。
        if (trade.getStatus() != TradeStatus.IN_PROGRESS) {

            throw new ProductConflictException(
                    "当前交易已结束，无法确认履约"
            );
        }

        if (!"TRADING".equals(product.getStatus())) {

            throw new IllegalStateException(
                    "正式交易与商品状态不一致"
            );
        }

        boolean isSeller =
                userId.equals(trade.getSellerId());

        // 7. 单方重复确认的幂等处理。
        boolean alreadyConfirmed = isSeller
                ? trade.getSellerConfirmedAt() != null
                : trade.getBuyerConfirmedAt() != null;

        if (alreadyConfirmed) {

            return TradeConfirmationResponse.from(
                    trade,
                    now
            );
        }

        // 8. 新增确认时，对方账户仍需有效。
        requireActiveAccount(counterpartyAccount);

        // 9. 超时后不允许新增确认。
        if (trade.getFulfillmentDeadline() == null) {

            throw new IllegalStateException(
                    "正式交易履约期限不存在"
            );
        }

        if (!now.isBefore(
                trade.getFulfillmentDeadline()
        )) {

            throw new ProductConflictException(
                    "交易履约期限已到，无法确认"
            );
        }

        // 10. 记录当前用户首次确认时间。
        if (isSeller) {

            trade.setSellerConfirmedAt(now);

        } else {

            trade.setBuyerConfirmedAt(now);
        }

        // 11. 判断双方是否都已经确认。
        boolean bothConfirmed =
                trade.getSellerConfirmedAt() != null
                && trade.getBuyerConfirmedAt() != null;

        if (bothConfirmed) {

            trade.setStatus(TradeStatus.COMPLETED);
            trade.setCompletedAt(now);
        }

        // 12. 持久化交易确认信息。
        requireOneRow(
                tradeMapper.updateFulfillmentConfirmation(
                        trade
                ),
                "交易履约确认更新失败"
        );

        // 13. 如果双方确认，则同时更新商品状态。
        if (bothConfirmed) {

            requireOneRow(
                    productMapper.markProductSold(
                            product.getId(),
                            product.getSellerId(),
                            product.getVersion()
                    ),
                    "商品售出状态更新失败"
            );
        }

        // 保持内存对象版本与本次SQL更新一致。
        trade.setVersion(
                trade.getVersion() + 1
        );

        return TradeConfirmationResponse.from(
                trade,
                now
        );
    }

    // =================================================
    // 参数校验
    // =================================================

    private void validateRequest(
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
    }

    // =================================================
    // 交易参与者校验
    // =================================================

    private void requireParticipant(
            Trade trade,
            Long userId
    ) {

        boolean participant =
                userId.equals(trade.getSellerId())
                || userId.equals(trade.getBuyerId());

        if (!participant) {

            throw new AccessDeniedException(
                    "无权操作该正式交易"
            );
        }
    }

    // =================================================
    // 账户状态校验
    // =================================================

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

    // =================================================
    // 验证加锁前后的关联关系
    // =================================================

    private void requireSameAssociation(
            Trade snapshot,
            Trade trade,
            Product product
    ) {

        boolean valid =
                snapshot.getId().equals(
                        trade.getId()
                )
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

    private void requireOneRow(
            int updated,
            String message
    ) {

        if (updated != 1) {

            throw new ProductConflictException(
                    message
            );
        }
    }

    private LocalDateTime now() {

        return LocalDateTime.now(clock)
                .truncatedTo(ChronoUnit.MILLIS);
    }
}