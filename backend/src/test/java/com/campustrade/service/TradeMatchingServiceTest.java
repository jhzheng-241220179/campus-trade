
package com.campustrade.service;

import com.campustrade.config.ReservationProperties;
import com.campustrade.dto.TradeMatchingResponse;
import com.campustrade.exception.ProductConflictException;
import com.campustrade.exception.ProductNotFoundException;
import com.campustrade.mapper.*;
import com.campustrade.model.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.security.access.AccessDeniedException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TradeMatchingServiceTest {

    private static final Long PRODUCT_ID = 10L;
    private static final Long SELLER_ID = 2L;
    private static final Long BUYER_ID = 5L;
    private static final Long ROUND_ID = 100L;
    private static final Long RESERVATION_ID = 200L;

    private static final LocalDateTime NOW =
            LocalDateTime.of(2026, 11, 27, 14, 0);

    private ProductMapper productMapper;
    private UserMapper userMapper;
    private ReservationRoundMapper roundMapper;
    private ProductReservationMapper reservationMapper;
    private ReservationQueueMapper queueMapper;
    private ReservationDrawService drawService;

    private ReservationProperties properties;
    private TradeMatchingService service;

    private User seller;
    private Product product;
    private ReservationRound round;
    private ProductReservation candidate;

    @BeforeEach
    void setUp() {
        productMapper = mock(ProductMapper.class);
        userMapper = mock(UserMapper.class);
        roundMapper = mock(ReservationRoundMapper.class);
        reservationMapper = mock(ProductReservationMapper.class);
        queueMapper = mock(ReservationQueueMapper.class);
        drawService = mock(ReservationDrawService.class);

        properties = new ReservationProperties();

        Clock clock = Clock.fixed(
                Instant.parse("2026-11-27T06:00:00Z"),
                ZoneId.of("Asia/Shanghai")
        );

        service = new TradeMatchingService(
                productMapper,
                userMapper,
                roundMapper,
                reservationMapper,
                queueMapper,
                drawService,
                properties,
                clock
        );

        seller = new User();
        seller.setId(SELLER_ID);
        seller.setStatus("ACTIVE");
        seller.setEmailVerified(true);

        product = new Product();
        product.setId(PRODUCT_ID);
        product.setSellerId(SELLER_ID);
        product.setStatus("PUBLISHED");

        round = new ReservationRound();
        round.setId(ROUND_ID);
        round.setProductId(PRODUCT_ID);
        round.setStatus(ReservationRoundStatus.OPEN);
        round.setFirstReservedAt(NOW.minusSeconds(30));
        round.setPriorityEndsAt(NOW.plusSeconds(30));
        round.setCoolingEndsAt(NOW.plusMinutes(30).minusSeconds(30));
        round.setSellerResponseDeadline(
                NOW.plusMinutes(60).minusSeconds(30)
        );
        round.setVersion(0);
        round.setDrawVersion(0);

        candidate = new ProductReservation();
        candidate.setId(RESERVATION_ID);
        candidate.setRoundId(ROUND_ID);
        candidate.setBuyerId(BUYER_ID);
        candidate.setStatus(ReservationStatus.ACTIVE);
        candidate.setReservationOrder(1);
        candidate.setQueuePosition(1);
        candidate.setVersion(0);

        when(userMapper.findByIdForUpdate(SELLER_ID))
                .thenReturn(seller);

        when(productMapper.findByIdForUpdate(PRODUCT_ID))
                .thenReturn(product);

        when(roundMapper.findActiveByProductIdForUpdate(
                PRODUCT_ID
        )).thenReturn(round);

        when(queueMapper.findActiveQueueForUpdate(
                ROUND_ID
        )).thenReturn(List.of(candidate));

        when(roundMapper.startMatching(
                eq(ROUND_ID),
                any(LocalDateTime.class),
                any(LocalDateTime.class),
                anyInt()
        )).thenReturn(1);

        when(reservationMapper.invite(
                anyLong(),
                eq(ROUND_ID),
                any(LocalDateTime.class),
                any(LocalDateTime.class),
                anyInt()
        )).thenReturn(1);
    }

    private TradeMatchingResponse startMatching() {
        return service.startMatching(
                PRODUCT_ID,
                SELLER_ID,
                ROUND_ID
        );
    }

    // 1. 优先期内可以直接邀请首位买家。
    @Test
    void sellerCanInviteDuringPriorityWindow() {
        TradeMatchingResponse response = startMatching();

        assertEquals(PRODUCT_ID, response.productId());
        assertEquals(ROUND_ID, response.roundId());
        assertEquals(BUYER_ID, response.buyerId());

        assertEquals(
                ReservationRoundStatus.MATCHING,
                response.roundStatus()
        );

        assertEquals(
                ReservationStatus.INVITED,
                response.reservationStatus()
        );

        assertEquals(NOW, response.frozenAt());
        assertEquals(NOW, response.invitedAt());

        assertEquals(
                NOW.plusMinutes(60),
                response.matchingDeadline()
        );

        assertEquals(
                NOW.plusMinutes(15),
                response.invitationDeadline()
        );

        verifyNoInteractions(drawService);

        InOrder order = inOrder(
                userMapper,
                productMapper,
                roundMapper,
                queueMapper,
                reservationMapper
        );

        order.verify(userMapper)
                .findByIdForUpdate(SELLER_ID);

        order.verify(productMapper)
                .findByIdForUpdate(PRODUCT_ID);

        order.verify(roundMapper)
                .findActiveByProductIdForUpdate(PRODUCT_ID);

        order.verify(queueMapper)
                .findActiveQueueForUpdate(ROUND_ID);

        order.verify(roundMapper).startMatching(
                ROUND_ID,
                NOW,
                NOW.plusMinutes(60),
                0
        );

        order.verify(reservationMapper).invite(
                RESERVATION_ID,
                ROUND_ID,
                NOW,
                NOW.plusMinutes(15),
                0
        );
    }

    // 2. 已冻结轮次应保留原来的冻结时间。
    @Test
    void frozenRoundPreservesOriginalFrozenTime() {
        LocalDateTime frozenAt = NOW.minusMinutes(5);

        round.setStatus(ReservationRoundStatus.FROZEN);
        round.setFrozenAt(frozenAt);
        round.setDrawVersion(1);
        round.setFirstReservedAt(NOW.minusMinutes(35));
        round.setPriorityEndsAt(NOW.minusMinutes(34));
        round.setCoolingEndsAt(frozenAt);
        round.setSellerResponseDeadline(NOW.plusMinutes(25));

        TradeMatchingResponse response = startMatching();

        assertEquals(frozenAt, response.frozenAt());

        verifyNoInteractions(drawService);
    }

    // 3. 已完成抽签时应选择最新排名第一的买家。
    @Test
    void existingDrawUsesCurrentQueueRanking() {
        round.setDrawVersion(2);
        round.setPriorityEndsAt(NOW.minusMinutes(1));

        ProductReservation winner = new ProductReservation();
        winner.setId(201L);
        winner.setRoundId(ROUND_ID);
        winner.setBuyerId(6L);
        winner.setStatus(ReservationStatus.ACTIVE);
        winner.setQueuePosition(1);
        winner.setReservationOrder(2);
        winner.setVersion(3);

        candidate.setQueuePosition(2);

        when(queueMapper.findActiveQueueForUpdate(ROUND_ID))
                .thenReturn(List.of(winner, candidate));

        TradeMatchingResponse response = startMatching();

        assertEquals(6L, response.buyerId());
        assertEquals(201L, response.reservationId());

        verify(reservationMapper).invite(
                201L,
                ROUND_ID,
                NOW,
                NOW.plusMinutes(15),
                3
        );

        verifyNoInteractions(drawService);
    }

    // 4. 优先期结束但尚未抽签时，补做首次抽签。
    @Test
    void missingFirstDrawIsCompletedBeforeInvitation() {
        round.setPriorityEndsAt(NOW);

        when(drawService.drawAfterPriority(round, NOW))
                .thenAnswer(invocation -> {
                    round.setDrawVersion(1);
                    round.setVersion(1);
                    candidate.setVersion(2);
                    return true;
                });

        startMatching();

        InOrder order = inOrder(
                drawService,
                queueMapper,
                roundMapper,
                reservationMapper
        );

        order.verify(drawService)
                .drawAfterPriority(round, NOW);

        order.verify(queueMapper)
                .findActiveQueueForUpdate(ROUND_ID);

        order.verify(roundMapper).startMatching(
                ROUND_ID,
                NOW,
                NOW.plusMinutes(60),
                1
        );

        order.verify(reservationMapper).invite(
                RESERVATION_ID,
                ROUND_ID,
                NOW,
                NOW.plusMinutes(15),
                2
        );
    }

    // 5. 补做首次抽签失败时，不允许邀请。
    @Test
    void failedFirstDrawRejectsMatching() {
        round.setPriorityEndsAt(NOW);

        when(drawService.drawAfterPriority(round, NOW))
                .thenReturn(false);

        assertThrows(
                ProductConflictException.class,
                this::startMatching
        );

        verifyNoInteractions(reservationMapper);
    }

    // 6. 非商品卖家不能发出邀请。
    @Test
    void nonOwnerCannotStartMatching() {
        product.setSellerId(99L);

        assertThrows(
                AccessDeniedException.class,
                this::startMatching
        );

        verifyNoInteractions(roundMapper, reservationMapper);
    }

    // 7. 被封禁的账户不能发出邀请。
    @Test
    void bannedSellerCannotStartMatching() {
        seller.setStatus("BANNED");

        assertThrows(
                AccessDeniedException.class,
                this::startMatching
        );

        verifyNoInteractions(productMapper, reservationMapper);
    }

    // 8. 未验证邮箱的账户不能发出邀请。
    @Test
    void unverifiedSellerCannotStartMatching() {
        seller.setEmailVerified(false);

        assertThrows(
                AccessDeniedException.class,
                this::startMatching
        );

        verifyNoInteractions(productMapper, reservationMapper);
    }

    // 9. 商品不存在。
    @Test
    void missingProductIsRejected() {
        when(productMapper.findByIdForUpdate(PRODUCT_ID))
                .thenReturn(null);

        assertThrows(
                ProductNotFoundException.class,
                this::startMatching
        );

        verifyNoInteractions(roundMapper, reservationMapper);
    }

    // 10. 旧轮次请求不能操作新轮次。
    @Test
    void staleRoundIdIsRejected() {
        assertThrows(
                ProductConflictException.class,
                () -> service.startMatching(
                        PRODUCT_ID,
                        SELLER_ID,
                        99L
                )
        );

        verifyNoInteractions(queueMapper, reservationMapper);
    }

    // 11. 不允许重复发起交易匹配。
    @Test
    void matchingRoundRejectsRepeatedInvitation() {
        round.setStatus(ReservationRoundStatus.MATCHING);

        assertThrows(
                ProductConflictException.class,
                this::startMatching
        );

        verifyNoInteractions(queueMapper, reservationMapper);
    }

    // 12. 到达卖家响应截止时间时禁止发出邀请。
    @Test
    void sellerDeadlineIsExclusive() {
        round.setSellerResponseDeadline(NOW);

        assertThrows(
                ProductConflictException.class,
                this::startMatching
        );

        verifyNoInteractions(queueMapper, reservationMapper);
    }

    // 13. 候补队列为空时拒绝交易匹配。
    @Test
    void emptyQueueCannotStartMatching() {
        when(queueMapper.findActiveQueueForUpdate(ROUND_ID))
                .thenReturn(List.of());

        assertThrows(
                ProductConflictException.class,
                this::startMatching
        );

        verifyNoInteractions(reservationMapper);
    }

    // 14. 买家响应期限不得超过整体匹配期限。
    @Test
    void invitationDeadlineIsLimitedByMatchingDeadline() {
        properties.setMatchingPeriod(Duration.ofMinutes(5));

        TradeMatchingResponse response = startMatching();

        assertEquals(
                NOW.plusMinutes(5),
                response.matchingDeadline()
        );

        assertEquals(
                NOW.plusMinutes(5),
                response.invitationDeadline()
        );
    }

    // 15. 数据库邀请更新失败时应抛出异常。
    @Test
    void failedInvitationUpdateThrowsConflict() {
        when(reservationMapper.invite(
                eq(RESERVATION_ID),
                eq(ROUND_ID),
                any(LocalDateTime.class),
                any(LocalDateTime.class),
                eq(0)
        )).thenReturn(0);

        assertThrows(
                ProductConflictException.class,
                this::startMatching
        );

        verify(roundMapper).startMatching(
                ROUND_ID,
                NOW,
                NOW.plusMinutes(60),
                0
        );
    }
}
