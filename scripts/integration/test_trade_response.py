from concurrent.futures import ThreadPoolExecutor
from threading import Barrier
from datetime import datetime
from decimal import Decimal
from getpass import getpass

from client import CampusTradeClient, ApiError

from fixtures import (
    connect_database,
    create_test_accounts,
)

from test_reservation import (
    check,
    wait_until,
    query_database,
    get_draws,
    cleanup,
)

from test_trade_matching import start_matching

from test_reservation_security import (
    ban_user,
    unban_user,
)


# ==================================================
# 基础配置
# ==================================================

BUYER_RESPONSE_SECONDS = 20
MATCHING_SECONDS = 60
FULFILLMENT_SECONDS = 72 * 3600

BUYER_KEYS = [
    "buyer_a",
    "buyer_b",
    "buyer_c",
    "buyer_d",
]


# ==================================================
# 数据库查询辅助方法
# ==================================================

def get_round(connection, round_id):

    return query_database(
        connection,
        """
        SELECT *
        FROM reservation_rounds
        WHERE id = %s
        """,
        (round_id,)
    )[0]


def get_product(connection, product_id):

    return query_database(
        connection,
        """
        SELECT *
        FROM products
        WHERE id = %s
        """,
        (product_id,)
    )[0]


def get_reservations(connection, round_id):

    return query_database(
        connection,
        """
        SELECT *
        FROM product_reservations
        WHERE round_id = %s
        ORDER BY id
        """,
        (round_id,)
    )


def get_matching_queue(connection, round_id):

    return query_database(
        connection,
        """
        SELECT *
        FROM product_reservations
        WHERE round_id = %s
          AND status IN ('ACTIVE', 'INVITED')
        ORDER BY queue_position
        """,
        (round_id,)
    )


def get_reservation(connection, reservation_id):

    return query_database(
        connection,
        """
        SELECT *
        FROM product_reservations
        WHERE id = %s
        """,
        (reservation_id,)
    )[0]


def get_trades(connection, round_id):

    return query_database(
        connection,
        """
        SELECT *
        FROM trades
        WHERE round_id = %s
        ORDER BY id
        """,
        (round_id,)
    )


def get_user_status(connection, user_id):

    return query_database(
        connection,
        """
        SELECT status
        FROM users
        WHERE id = %s
        """,
        (user_id,)
    )[0]["status"]


# ==================================================
# HTTP 请求辅助方法
# ==================================================

def respond(
    client,
    product_id,
    round_id,
    reservation_id,
    action,
    expected_status=200
):

    return client.request(
        "POST",
        f"/api/products/{product_id}/matching/{action}",
        params={
            "roundId": round_id,
            "reservationId": reservation_id,
        },
        expected_status=expected_status
    )


def get_client_by_buyer_id(
    clients,
    accounts,
    buyer_id
):

    for key, account in accounts.items():

        if account.id == buyer_id:
            return clients[key]

    raise AssertionError(
        f"No client found for buyer {buyer_id}"
    )


# ==================================================
# 初始化匹配场景
# ==================================================

def prepare_matching(
    connection,
    clients,
    product_id,
    buyer_count=2
):

    round_id = None

    for key in BUYER_KEYS[:buyer_count]:

        response = clients[key].reserve(
            product_id
        )

        if round_id is None:
            round_id = response["roundId"]

        check(
            response["roundId"] == round_id,
            "Buyer joined expected round"
        )

    response = start_matching(
        clients["seller"],
        product_id,
        round_id
    )

    round_record = get_round(
        connection,
        round_id
    )

    queue = get_matching_queue(
        connection,
        round_id
    )

    check(
        round_record["status"] == "MATCHING",
        "Round entered MATCHING"
    )

    check(
        len(queue) == buyer_count,
        "Matching queue size is correct"
    )

    check(
        queue[0]["status"] == "INVITED",
        "First candidate received invitation"
    )

    check(
        queue[0]["id"] == response["reservationId"],
        "Invitation response matches database"
    )

    check(
        all(
            row["status"] == "ACTIVE"
            for row in queue[1:]
        ),
        "Other candidates remain ACTIVE"
    )

    matching_seconds = (
        round_record["matching_deadline"]
        - round_record["seller_responded_at"]
    ).total_seconds()

    check(
        matching_seconds == MATCHING_SECONDS,
        "Matching period uses integration configuration"
    )

    invitation_seconds = (
        queue[0]["invitation_deadline"]
        - queue[0]["invited_at"]
    ).total_seconds()

    check(
        invitation_seconds == BUYER_RESPONSE_SECONDS,
        "Buyer response period uses integration configuration"
    )

    return round_id, queue


# ==================================================
# 公共断言
# ==================================================

def verify_queue_order(
    connection,
    round_id,
    expected_ids
):

    queue = get_matching_queue(
        connection,
        round_id
    )

    check(
        [row["id"] for row in queue] == expected_ids,
        "Relative queue order is preserved"
    )

    check(
        [row["queue_position"] for row in queue]
        == list(range(1, len(queue) + 1)),
        "Queue positions are continuous"
    )

    if queue:

        check(
            queue[0]["status"] == "INVITED",
            "First candidate is INVITED"
        )

        check(
            all(
                row["status"] == "ACTIVE"
                for row in queue[1:]
            ),
            "Remaining candidates are ACTIVE"
        )

    return queue


def verify_draw_unchanged(
    connection,
    round_id,
    old_round,
    old_draws
):

    current = get_round(
        connection,
        round_id
    )

    check(
        current["draw_version"]
        == old_round["draw_version"],
        "Draw version is unchanged"
    )

    check(
        get_draws(connection, round_id)
        == old_draws,
        "Draw history is unchanged"
    )

    check(
        current["matching_deadline"]
        == old_round["matching_deadline"],
        "Overall matching deadline is unchanged"
    )


def verify_no_trade(connection, round_id):

    check(
        len(get_trades(connection, round_id)) == 0,
        "No formal trade was created"
    )


def verify_closed(
    connection,
    product_id,
    round_id,
    reason
):

    round_record = get_round(
        connection,
        round_id
    )

    check(
        round_record["status"] == "CANCELLED",
        "Round is CANCELLED"
    )

    check(
        round_record["close_reason"] == reason,
        f"Close reason is {reason}"
    )

    check(
        len(
            get_matching_queue(
                connection,
                round_id
            )
        ) == 0,
        "No active matching candidates remain"
    )

    verify_no_trade(
        connection,
        round_id
    )


def verify_trade_created(
    connection,
    product_id,
    round_id,
    winner,
    response
):

    trades = get_trades(
        connection,
        round_id
    )

    check(
        len(trades) == 1,
        "Exactly one formal trade exists"
    )

    trade = trades[0]

    product = get_product(
        connection,
        product_id
    )

    round_record = get_round(
        connection,
        round_id
    )

    check(
        product["status"] == "TRADING",
        "Product entered TRADING"
    )

    check(
        round_record["status"] == "COMPLETED",
        "Round entered COMPLETED"
    )

    check(
        trade["status"] == "IN_PROGRESS",
        "Trade entered IN_PROGRESS"
    )

    check(
        trade["id"] == response["tradeId"],
        "Trade ID matches API response"
    )

    check(
        trade["product_id"] == product_id,
        "Trade product ID is correct"
    )

    check(
        trade["round_id"] == round_id,
        "Trade round ID is correct"
    )

    check(
        trade["reservation_id"] == winner["id"],
        "Trade reservation ID is correct"
    )

    check(
        trade["seller_id"] == product["seller_id"],
        "Trade seller ID is correct"
    )

    check(
        trade["buyer_id"] == winner["buyer_id"],
        "Trade buyer ID is correct"
    )

    check(
        trade["price"] == Decimal("99.00"),
        "Trade price snapshot is correct"
    )

    fulfillment_seconds = (
        trade["fulfillment_deadline"]
        - trade["created_at"]
    ).total_seconds()

    check(
        fulfillment_seconds == FULFILLMENT_SECONDS,
        "Fulfillment period is exactly 72 hours"
    )

    check(
        datetime.fromisoformat(
            response["fulfillmentDeadline"]
        ) == trade["fulfillment_deadline"],
        "API fulfillment deadline matches database"
    )

    reservations = get_reservations(
        connection,
        round_id
    )

    accepted = [
        row for row in reservations
        if row["status"] == "ACCEPTED"
    ]

    check(
        len(accepted) == 1,
        "Exactly one reservation is ACCEPTED"
    )

    check(
        accepted[0]["id"] == winner["id"],
        "Accepted reservation belongs to winner"
    )

    check(
        all(
            row["status"] not in (
                "ACTIVE",
                "INVITED"
            )
            for row in reservations
        ),
        "All remaining candidates are closed"
    )

    check(
        all(
            row["queue_position"] is None
            for row in reservations
        ),
        "All queue positions are released"
    )


# ==================================================
# IT-01：买家接受邀请
# ==================================================

def test_accept(
    connection,
    clients,
    product_id,
    accounts
):

    round_id, queue = prepare_matching(
        connection,
        clients,
        product_id,
        buyer_count=3
    )

    winner = queue[0]

    old_round = get_round(
        connection,
        round_id
    )

    old_draws = get_draws(
        connection,
        round_id
    )

    buyer = get_client_by_buyer_id(
        clients,
        accounts,
        winner["buyer_id"]
    )

    response = respond(
        buyer,
        product_id,
        round_id,
        winner["id"],
        "accept"
    )

    check(
        response["reservationStatus"] == "ACCEPTED",
        "API reports ACCEPTED"
    )

    check(
        response["roundStatus"] == "COMPLETED",
        "API reports COMPLETED"
    )

    verify_trade_created(
        connection,
        product_id,
        round_id,
        winner,
        response
    )

    for candidate in queue[1:]:

        row = get_reservation(
            connection,
            candidate["id"]
        )

        check(
            row["status"] == "CANCELLED",
            "Remaining candidate is CANCELLED"
        )

        check(
            row["cancel_reason"] == "MATCH_ACCEPTED",
            "Candidate cancellation reason is correct"
        )

    verify_draw_unchanged(
        connection,
        round_id,
        old_round,
        old_draws
    )


# ==================================================
# IT-02：拒绝邀请及候补递补
# ==================================================

def test_decline(
    connection,
    clients,
    product_id,
    accounts
):

    round_id, queue = prepare_matching(
        connection,
        clients,
        product_id,
        buyer_count=3
    )

    old_round = get_round(
        connection,
        round_id
    )

    old_draws = get_draws(
        connection,
        round_id
    )

    winner = queue[0]

    buyer = get_client_by_buyer_id(
        clients,
        accounts,
        winner["buyer_id"]
    )

    response = respond(
        buyer,
        product_id,
        round_id,
        winner["id"],
        "decline"
    )

    check(
        response["reservationStatus"] == "DECLINED",
        "API reports DECLINED"
    )

    check(
        response["roundStatus"] == "MATCHING",
        "Round remains MATCHING"
    )

    declined = get_reservation(
        connection,
        winner["id"]
    )

    check(
        declined["status"] == "DECLINED",
        "Original invitation is DECLINED"
    )

    check(
        declined["queue_position"] is None,
        "Declined candidate released queue position"
    )

    check(
        declined["responded_at"] is not None,
        "Buyer response time is recorded"
    )

    new_queue = verify_queue_order(
        connection,
        round_id,
        [
            row["id"]
            for row in queue[1:]
        ]
    )

    check(
        response["nextInvitedReservationId"]
        == new_queue[0]["id"],
        "API reports the next candidate"
    )

    check(
        new_queue[0]["invitation_deadline"]
        <= old_round["matching_deadline"],
        "New invitation respects overall deadline"
    )

    verify_draw_unchanged(
        connection,
        round_id,
        old_round,
        old_draws
    )

    verify_no_trade(
        connection,
        round_id
    )


# ==================================================
# IT-03：所有买家拒绝
# ==================================================

def test_all_decline(
    connection,
    clients,
    product_id,
    accounts
):

    round_id, queue = prepare_matching(
        connection,
        clients,
        product_id,
        buyer_count=2
    )

    for candidate in queue:

        buyer = get_client_by_buyer_id(
            clients,
            accounts,
            candidate["buyer_id"]
        )

        response = respond(
            buyer,
            product_id,
            round_id,
            candidate["id"],
            "decline"
        )

    check(
        response["roundStatus"] == "CANCELLED",
        "Last decline closes matching round"
    )

    verify_closed(
        connection,
        product_id,
        round_id,
        "NO_CANDIDATES"
    )

    check(
        get_product(
            connection,
            product_id
        )["status"] == "PUBLISHED",
        "Product remains PUBLISHED"
    )

    check(
        all(
            row["status"] == "DECLINED"
            for row in get_reservations(
                connection,
                round_id
            )
        ),
        "All candidates remain DECLINED"
    )

    fresh = clients["buyer_c"].reserve(
        product_id
    )

    check(
        fresh["roundId"] != round_id,
        "Product supports a new reservation round"
    )


# ==================================================
# IT-04：买家响应超时
# ==================================================

def test_buyer_timeout(
    connection,
    clients,
    product_id,
    accounts
):

    round_id, queue = prepare_matching(
        connection,
        clients,
        product_id,
        buyer_count=3
    )

    old_round = get_round(
        connection,
        round_id
    )

    old_draws = get_draws(
        connection,
        round_id
    )

    print("[INFO] Waiting for buyer timeout...")

    expired = wait_until(
        lambda: get_reservation(
            connection,
            queue[0]["id"]
        ),
        lambda row: row["status"] == "EXPIRED",
        timeout=35
    )

    check(
        expired["responded_at"] is None,
        "Expired invitation has no buyer response"
    )

    check(
        expired["queue_position"] is None,
        "Expired invitation released its queue position"
    )

    verify_queue_order(
        connection,
        round_id,
        [
            row["id"]
            for row in queue[1:]
        ]
    )

    verify_draw_unchanged(
        connection,
        round_id,
        old_round,
        old_draws
    )

    verify_no_trade(
        connection,
        round_id
    )


# ==================================================
# IT-05：整体匹配超时
# ==================================================

def test_matching_timeout(
    connection,
    clients,
    product_id,
    accounts
):

    round_id, queue = prepare_matching(
        connection,
        clients,
        product_id,
        buyer_count=4
    )

    old_round = get_round(
        connection,
        round_id
    )

    old_draws = get_draws(
        connection,
        round_id
    )

    print("[INFO] Waiting for matching timeout...")

    wait_until(
        lambda: get_round(
            connection,
            round_id
        ),
        lambda row: row["status"] == "CANCELLED",
        timeout=80
    )

    verify_closed(
        connection,
        product_id,
        round_id,
        "MATCHING_TIMEOUT"
    )

    last_candidate = get_reservation(
        connection,
        queue[-1]["id"]
    )

    check(
        last_candidate["status"] == "CANCELLED",
        "Last waiting candidate is CANCELLED"
    )

    check(
        last_candidate["invited_at"] is None,
        "No invitation issued after matching deadline"
    )

    for row in get_reservations(
        connection,
        round_id
    ):

        if row["invitation_deadline"] is not None:

            check(
                row["invitation_deadline"]
                <= old_round["matching_deadline"],
                "Invitation deadline never exceeds matching deadline"
            )

    verify_draw_unchanged(
        connection,
        round_id,
        old_round,
        old_draws
    )


# ==================================================
# IT-06：卖家响应超时
# ==================================================

def test_seller_timeout(
    connection,
    clients,
    product_id,
    accounts
):

    response = clients["buyer_a"].reserve(
        product_id
    )

    round_id = response["roundId"]

    clients["buyer_b"].reserve(
        product_id
    )

    print("[INFO] Waiting for seller timeout...")

    wait_until(
        lambda: get_round(
            connection,
            round_id
        ),
        lambda row: row["status"] == "CANCELLED",
        timeout=145
    )

    verify_closed(
        connection,
        product_id,
        round_id,
        "SELLER_TIMEOUT"
    )

    check(
        get_product(
            connection,
            product_id
        )["status"] == "PUBLISHED",
        "Product remains available"
    )

    new_round = clients["buyer_c"].reserve(
        product_id
    )

    check(
        new_round["roundId"] != round_id,
        "New round can start after seller timeout"
    )


# ==================================================
# IT-07：封禁当前受邀买家
# ==================================================

def test_ban_invited_buyer(
    connection,
    clients,
    product_id,
    accounts
):

    round_id, queue = prepare_matching(
        connection,
        clients,
        product_id,
        buyer_count=3
    )

    old_round = get_round(
        connection,
        round_id
    )

    old_draws = get_draws(
        connection,
        round_id
    )

    winner = queue[0]

    ban_user(
        clients["admin"],
        winner["buyer_id"]
    )

    check(
        get_user_status(
            connection,
            winner["buyer_id"]
        ) == "BANNED",
        "Invited buyer account is banned"
    )

    cancelled = get_reservation(
        connection,
        winner["id"]
    )

    check(
        cancelled["status"] == "CANCELLED",
        "Banned buyer invitation is CANCELLED"
    )

    check(
        cancelled["cancel_reason"] == "BUYER_BANNED",
        "Buyer ban cancellation reason is correct"
    )

    verify_queue_order(
        connection,
        round_id,
        [
            row["id"]
            for row in queue[1:]
        ]
    )

    verify_draw_unchanged(
        connection,
        round_id,
        old_round,
        old_draws
    )

    unban_user(
        clients["admin"],
        winner["buyer_id"]
    )

    check(
        get_reservation(
            connection,
            winner["id"]
        )["status"] == "CANCELLED",
        "Unban does not restore cancelled invitation"
    )


# ==================================================
# IT-08：封禁普通候补
# ==================================================

def test_ban_waiting_buyer(
    connection,
    clients,
    product_id,
    accounts
):

    round_id, queue = prepare_matching(
        connection,
        clients,
        product_id,
        buyer_count=3
    )

    old_round = get_round(
        connection,
        round_id
    )

    old_draws = get_draws(
        connection,
        round_id
    )

    winner = queue[0]
    waiting = queue[1]

    ban_user(
        clients["admin"],
        waiting["buyer_id"]
    )

    cancelled = get_reservation(
        connection,
        waiting["id"]
    )

    check(
        cancelled["status"] == "CANCELLED",
        "Banned waiting candidate is CANCELLED"
    )

    new_queue = verify_queue_order(
        connection,
        round_id,
        [
            winner["id"],
            queue[2]["id"],
        ]
    )

    check(
        new_queue[0]["invited_at"]
        == winner["invited_at"],
        "Current invitation time is preserved"
    )

    check(
        new_queue[0]["invitation_deadline"]
        == winner["invitation_deadline"],
        "Current invitation deadline is preserved"
    )

    verify_draw_unchanged(
        connection,
        round_id,
        old_round,
        old_draws
    )


# ==================================================
# IT-09A：封禁卖家
# ==================================================

def test_ban_seller(
    connection,
    clients,
    product_id,
    accounts
):

    round_id, queue = prepare_matching(
        connection,
        clients,
        product_id,
        buyer_count=2
    )

    old_round = get_round(
        connection,
        round_id
    )

    old_draws = get_draws(
        connection,
        round_id
    )

    ban_user(
        clients["admin"],
        accounts["seller"].id
    )

    verify_closed(
        connection,
        product_id,
        round_id,
        "SELLER_BANNED"
    )

    check(
        get_product(
            connection,
            product_id
        )["status"] == "DRAFT",
        "Banned seller product is withdrawn"
    )

    check(
        all(
            row["status"] == "CANCELLED"
            for row in get_reservations(
                connection,
                round_id
            )
        ),
        "All matching reservations are cancelled"
    )

    verify_draw_unchanged(
        connection,
        round_id,
        old_round,
        old_draws
    )


# ==================================================
# IT-09B：管理员强制下架
# ==================================================

def test_force_off_shelf(
    connection,
    clients,
    product_id,
    accounts
):

    round_id, queue = prepare_matching(
        connection,
        clients,
        product_id,
        buyer_count=2
    )

    clients["admin"].request(
        "POST",
        f"/api/admin/products/{product_id}/off-shelf"
    )

    verify_closed(
        connection,
        product_id,
        round_id,
        "ADMIN_OFF_SHELF"
    )

    check(
        get_product(
            connection,
            product_id
        )["status"] == "OFF_SHELF",
        "Product is OFF_SHELF"
    )


# ==================================================
# IT-10：越权及重复请求
# ==================================================

def test_security(
    connection,
    clients,
    product_id,
    accounts
):

    round_id, queue = prepare_matching(
        connection,
        clients,
        product_id,
        buyer_count=2
    )

    winner = queue[0]
    waiting = queue[1]

    buyer = get_client_by_buyer_id(
        clients,
        accounts,
        winner["buyer_id"]
    )

    other = get_client_by_buyer_id(
        clients,
        accounts,
        waiting["buyer_id"]
    )

    # 普通候补冒用受邀买家的预约ID。
    respond(
        other,
        product_id,
        round_id,
        winner["id"],
        "accept",
        expected_status=403
    )

    # 普通候补尝试接受自己的非邀请预约。
    respond(
        other,
        product_id,
        round_id,
        waiting["id"],
        "accept",
        expected_status=409
    )

    # 当前受邀买家发送错误轮次。
    respond(
        buyer,
        product_id,
        round_id + 1000000,
        winner["id"],
        "accept",
        expected_status=409
    )

    verify_no_trade(
        connection,
        round_id
    )

    check(
        get_reservation(
            connection,
            winner["id"]
        )["status"] == "INVITED",
        "Invalid requests do not change invitation"
    )

    response = respond(
        buyer,
        product_id,
        round_id,
        winner["id"],
        "accept"
    )

    # 已接受之后重复发送相同请求。
    respond(
        buyer,
        product_id,
        round_id,
        winner["id"],
        "accept",
        expected_status=409
    )

    verify_trade_created(
        connection,
        product_id,
        round_id,
        winner,
        response
    )


# ==================================================
# IT-11：真实数据库故障注入及回滚
# ==================================================

def test_transaction_rollback(
    connection,
    clients,
    product_id,
    accounts
):

    round_id, queue = prepare_matching(
        connection,
        clients,
        product_id,
        buyer_count=2
    )

    winner = queue[0]

    buyer = get_client_by_buyer_id(
        clients,
        accounts,
        winner["buyer_id"]
    )

    old_product = get_product(
        connection,
        product_id
    )

    old_round = get_round(
        connection,
        round_id
    )

    old_reservations = get_reservations(
        connection,
        round_id
    )

    # 预置本轮次的冲突交易。
    # 仅限独立测试数据库。
    with connection.cursor() as cursor:

        cursor.execute(
            """
            INSERT INTO trades (
                product_id,
                round_id,
                reservation_id,
                seller_id,
                buyer_id,
                price,
                status,
                fulfillment_deadline,
                created_at,
                cancelled_at,
                cancellation_reason
            )
            VALUES (
                %s, %s, %s, %s, %s, %s,
                'CANCELLED',
                DATE_ADD(
                    CURRENT_TIMESTAMP(3),
                    INTERVAL 72 HOUR
                ),
                CURRENT_TIMESTAMP(3),
                CURRENT_TIMESTAMP(3),
                'ADMIN_CANCELLED'
            )
            """,
            (
                product_id,
                round_id,
                winner["id"],
                old_product["seller_id"],
                winner["buyer_id"],
                old_product["price"],
            )
        )

        conflict_trade_id = cursor.lastrowid

    connection.commit()

    print(
        "[INFO] Injected conflicting trade:",
        conflict_trade_id
    )

    old_trades = get_trades(
        connection,
        round_id
    )

    # 接受邀请应当在插入正式交易时失败。
    respond(
        buyer,
        product_id,
        round_id,
        winner["id"],
        "accept",
        expected_status=500
    )

    check(
        get_product(
            connection,
            product_id
        ) == old_product,
        "Product updates were rolled back"
    )

    check(
        get_round(
            connection,
            round_id
        ) == old_round,
        "Round updates were rolled back"
    )

    check(
        get_reservations(
            connection,
            round_id
        ) == old_reservations,
        "All reservation updates were rolled back"
    )

    check(
        get_trades(
            connection,
            round_id
        ) == old_trades,
        "No unexpected trade record was committed"
    )

    # 删除本次测试人为注入的冲突记录。
    with connection.cursor() as cursor:

        cursor.execute(
            """
            DELETE FROM trades
            WHERE id = %s
              AND round_id = %s
              AND product_id = %s
              AND status = 'CANCELLED'
            """,
            (
                conflict_trade_id,
                round_id,
                product_id,
            )
        )

        check(
            cursor.rowcount == 1,
            "Injected conflict record removed"
        )

    connection.commit()

    # 排除故障后，原邀请应当仍可接受。
    response = respond(
        buyer,
        product_id,
        round_id,
        winner["id"],
        "accept"
    )

    verify_trade_created(
        connection,
        product_id,
        round_id,
        winner,
        response
    )


# ==================================================
# IT-12：并发接受邀请
# ==================================================

def test_concurrent_accept(
    connection,
    clients,
    product_id,
    accounts
):

    round_id, queue = prepare_matching(
        connection,
        clients,
        product_id,
        buyer_count=2
    )

    winner = queue[0]

    winner_account = next(
        account
        for account in accounts.values()
        if account.id == winner["buyer_id"]
    )

    buyer_a = CampusTradeClient(
        "Concurrent Buyer A"
    )

    buyer_b = CampusTradeClient(
        "Concurrent Buyer B"
    )

    try:

        buyer_a.login(
            winner_account.email,
            winner_account.password
        )

        buyer_b.login(
            winner_account.email,
            winner_account.password
        )

        barrier = Barrier(2)

        def send_request(client):

            barrier.wait(timeout=10)

            try:

                response = respond(
                    client,
                    product_id,
                    round_id,
                    winner["id"],
                    "accept"
                )

                return 200, response

            except ApiError as error:

                return error.status, None

        with ThreadPoolExecutor(
            max_workers=2
        ) as executor:

            first = executor.submit(
                send_request,
                buyer_a
            )

            second = executor.submit(
                send_request,
                buyer_b
            )

            results = [
                first.result(timeout=20),
                second.result(timeout=20),
            ]

        statuses = sorted(
            status
            for status, response in results
        )

        print(
            "[INFO] Concurrent HTTP statuses:",
            statuses
        )

        check(
            statuses == [200, 409],
            "Exactly one concurrent request succeeded"
        )

        success_response = next(
            response
            for status, response in results
            if status == 200
        )

        verify_trade_created(
            connection,
            product_id,
            round_id,
            winner,
            success_response
        )

    finally:

        for client in [buyer_a, buyer_b]:

            try:
                client.logout()

            except Exception:
                pass

            finally:
                client.close()


# ==================================================
# 独立测试场景运行器
# ==================================================

def run_scenario(
    name,
    test_function,
    database_password
):

    print("\n" + "=" * 60)
    print(name)
    print("=" * 60)

    connection = connect_database(
        database_password
    )

    accounts = {}
    clients = {}

    product_id = None
    passed = False

    try:

        accounts = create_test_accounts(
            connection
        )

        for key, account in accounts.items():

            client = CampusTradeClient(
                account.name
            )

            clients[key] = client

            client.login(
                account.email,
                account.password
            )

        seller = clients["seller"]

        product_id = seller.create_product({
            "title": "IT trade response test",
            "description": name,
            "price": 99.00,
            "category": "OTHER",
            "conditionLevel": "GOOD",
        })

        seller.publish_product(
            product_id
        )

        print(
            f"[PASS] Product {product_id} published"
        )

        test_function(
            connection,
            clients,
            product_id,
            accounts
        )

        passed = True

        print(f"[PASS] {name}")

    finally:

        for client in clients.values():

            try:
                client.logout()

            except Exception:
                pass

            finally:
                client.close()

        try:

            if passed:

                cleanup(
                    connection,
                    accounts,
                    product_id
                )

            else:

                connection.rollback()

                print(
                    "[INFO] Failed test data retained "
                    "for debugging"
                )

                print(
                    "[INFO] Product ID:",
                    product_id
                )

                if "seller" in accounts:

                    print(
                        "[INFO] Seller ID:",
                        accounts["seller"].id
                    )

        finally:

            connection.close()


# ==================================================
# 主程序
# ==================================================

def main():

    password = getpass(
        "Test database app password: "
    )

    scenarios = [
        (
            "IT-01: Accept invitation",
            test_accept
        ),
        (
            "IT-02: Decline and advance queue",
            test_decline
        ),
        (
            "IT-03: All candidates decline",
            test_all_decline
        ),
        (
            "IT-04: Buyer response timeout",
            test_buyer_timeout
        ),
        (
            "IT-05: Overall matching timeout",
            test_matching_timeout
        ),
        (
            "IT-06: Seller response timeout",
            test_seller_timeout
        ),
        (
            "IT-07: Ban invited buyer",
            test_ban_invited_buyer
        ),
        (
            "IT-08: Ban waiting buyer",
            test_ban_waiting_buyer
        ),
        (
            "IT-09A: Ban seller",
            test_ban_seller
        ),
        (
            "IT-09B: Force product off shelf",
            test_force_off_shelf
        ),
        (
            "IT-10: Matching security",
            test_security
        ),
        (
            "IT-11: Real transaction rollback",
            test_transaction_rollback
        ),
        (
            "IT-12: Concurrent acceptance",
            test_concurrent_accept
        ),
    ]

    for index, (name, test_function) in enumerate(
        scenarios,
        start=1
    ):

        print(
            f"\nProgress: {index}/{len(scenarios)}"
        )

        run_scenario(
            name,
            test_function,
            password
        )

    print("\n" + "=" * 60)

    print(
        f"ALL {len(scenarios)} "
        "TRADE RESPONSE TESTS PASSED"
    )

    print("=" * 60)


if __name__ == "__main__":
    main()