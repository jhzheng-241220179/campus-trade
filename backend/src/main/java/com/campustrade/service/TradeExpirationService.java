package com.campustrade.service;

import com.campustrade.mapper.ProductMapper;
import com.campustrade.mapper.TradeMapper;
import com.campustrade.mapper.UserMapper;
import com.campustrade.model.Product;
import com.campustrade.model.Trade;
import com.campustrade.model.TradeStatus;
import com.campustrade.model.User;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

@Service
public class TradeExpirationService {

    private final UserMapper userMapper;
    private final ProductMapper productMapper;
    private final TradeMapper tradeMapper;

    private final TradeCancellationService cancellationService;

    private final Clock clock;

    public TradeExpirationService(
            UserMapper userMapper,
            ProductMapper productMapper,
            TradeMapper tradeMapper,
            TradeCancellationService cancellationService,
            Clock clock
    ) {
        this.userMapper = userMapper;
        this.productMapper = productMapper;
        this.tradeMapper = tradeMapper;
        this.cancellationService = cancellationService;
        this.clock = clock;
    }

    @Transactional(
            propagation = Propagation.REQUIRES_NEW,
            isolation = Isolation.READ_COMMITTED
    )
    public boolean processExpiredTrade(Long tradeId) {

        if (tradeId == null || tradeId <= 0) {

            throw new IllegalArgumentException(
                    "交易ID必须大于0"
            );
        }

        // 1. 获取交易关联关系。
        Trade snapshot =
                tradeMapper.findById(tradeId);

        if (snapshot == null
                || snapshot.getStatus()
                != TradeStatus.IN_PROGRESS) {

            return false;
        }

        // 2. 按照用户ID升序锁定双方账户。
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

        if (first == null || second == null) {

            throw new IllegalStateException(
                    "正式交易关联账户不存在"
            );
        }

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

        // 4. 锁定交易，重新读取最新状态。
        Trade trade =
                tradeMapper.findByIdForUpdate(tradeId);

        if (trade == null
                || trade.getStatus()
                != TradeStatus.IN_PROGRESS) {

            return false;
        }

        requireSameAssociation(
                snapshot,
                trade,
                product
        );

        // 5. 在获得所有锁之后重新读取当前时间。
        LocalDateTime now =
                LocalDateTime.now(clock)
                        .truncatedTo(ChronoUnit.MILLIS);

        if (trade.getFulfillmentDeadline() == null) {

            throw new IllegalStateException(
                    "正式交易履约期限不存在"
            );
        }

        // 交易可能已经成功延期。
        if (now.isBefore(
                trade.getFulfillmentDeadline()
        )) {

            return false;
        }

        if (!"TRADING".equals(product.getStatus())) {

            throw new IllegalStateException(
                    "正式交易与商品状态不一致"
            );
        }

        // 6. 复用公共取消逻辑。
        cancellationService.cancelLockedTrade(
                trade,
                product,
                "TIMEOUT",
                null,
                now
        );

        return true;
    }

    private void requireSameAssociation(
            Trade snapshot,
            Trade trade,
            Product product
    ) {

        boolean valid =
                Objects.equals(
                        snapshot.getId(),
                        trade.getId()
                )
                && Objects.equals(
                        snapshot.getProductId(),
                        trade.getProductId()
                )
                && Objects.equals(
                        snapshot.getSellerId(),
                        trade.getSellerId()
                )
                && Objects.equals(
                        snapshot.getBuyerId(),
                        trade.getBuyerId()
                )
                && Objects.equals(
                        product.getId(),
                        trade.getProductId()
                )
                && Objects.equals(
                        product.getSellerId(),
                        trade.getSellerId()
                );

        if (!valid) {

            throw new IllegalStateException(
                    "正式交易关联关系异常"
            );
        }
    }
}