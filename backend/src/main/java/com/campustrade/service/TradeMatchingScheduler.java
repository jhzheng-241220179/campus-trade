
package com.campustrade.service;

import com.campustrade.mapper.TradeMatchingMapper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashSet;
import java.util.Set;

@Component
@ConditionalOnProperty(
        prefix = "campustrade.reservation.scheduler",
        name = "enabled",
        havingValue = "true"
)
public class TradeMatchingScheduler {

    private static final Logger log =
            LoggerFactory.getLogger(
                    TradeMatchingScheduler.class
            );

    private static final int BATCH_SIZE = 100;

    private final TradeMatchingMapper matchingMapper;
    private final TradeResponseService responseService;
    private final Clock clock;

    public TradeMatchingScheduler(
            TradeMatchingMapper matchingMapper,
            TradeResponseService responseService,
            Clock clock
    ) {
        this.matchingMapper = matchingMapper;
        this.responseService = responseService;
        this.clock = clock;
    }

    @Scheduled(
            fixedDelayString =
                    "${campustrade.reservation.scheduler.interval-ms:1000}",
            initialDelayString =
                    "${campustrade.reservation.scheduler.initial-delay-ms:5000}"
    )
    public void scan() {

        LocalDateTime now = LocalDateTime.now(clock)
                .truncatedTo(ChronoUnit.MILLIS);

        Set<Long> roundIds = new LinkedHashSet<>();

        try {
            // 1. 优先扫描整体匹配超时。
            roundIds.addAll(
                    matchingMapper.findMatchingExpiredRoundIds(
                            now,
                            BATCH_SIZE
                    )
            );

            // 2. 扫描买家响应超时。
            roundIds.addAll(
                    matchingMapper.findBuyerExpiredRoundIds(
                            now,
                            BATCH_SIZE
                    )
            );

            // 3. 扫描卖家响应超时。
            roundIds.addAll(
                    matchingMapper.findSellerExpiredRoundIds(
                            now,
                            BATCH_SIZE
                    )
            );

        } catch (RuntimeException ex) {

            log.error(
                    "交易匹配超时任务扫描失败",
                    ex
            );

            return;
        }

        // 每个轮次独立执行事务。
        for (Long roundId : roundIds) {

            try {

                responseService.processExpiredRound(
                        roundId
                );

            } catch (RuntimeException ex) {

                log.error(
                        "交易匹配超时处理失败，roundId={}",
                        roundId,
                        ex
                );
            }
        }
    }
}
