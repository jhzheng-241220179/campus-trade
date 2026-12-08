from concurrent.futures import ThreadPoolExecutor
from threading import Barrier
from datetime import timedelta, datetime
from getpass import getpass

from client import CampusTradeClient, ApiError, BASE_URL

from test_reservation import (
    check,
    query_database,
    wait_until,
)

from test_trade_response import (
    run_scenario,
    prepare_matching,
    respond,
    get_product,
    get_round,
    get_reservations,
    get_user_status,
)

from test_reservation_security import (
    ban_user,
    unban_user,
)

from test_trade_fulfillment import (
    create_active_trade,
    get_trade,
    execute_update,
    confirm,
    verify_completed,
)

from test_trade_query import get_my_trade


# ==================================================
# 公共辅助方法
# ==================================================

def negotiate(
    client,
    trade_id,
    kind,
    action,
    version=None,
    expected_status=200
):

    params = None

    if version is not None:
        params = {"requestVersion": version}

    return client.request(
        "POST",
        f"/api/trades/{trade_id}/{kind}/{action}",
        params=params,
        expected_status=expected_status
    )


def admin_cancel(
    client,
    trade_id,
    reason,
    expected_status=200
):

    return client.request(
        "POST",
        f"/api/admin/trades/{trade_id}/cancel",
        json={"reason": reason},
        expected_status=expected_status
    )


def force_off_shelf(client, product_id):

    return client.request(
        "POST",
        f"/api/admin/products/{product_id}/off-shelf"
    )


def verify_request_cleared(trade):

    fields = [
        "pending_request_type",
        "pending_request_by",
        "pending_requested_at",
        "pending_request_version",
    ]

    check(
        all(trade[field] is None for field in fields),
        "Pending negotiation request cleared"
    )


def verify_cancelled(
    connection,
    product_id,
    trade_id,
    reason
):

    trade = get_trade(connection, trade_id)
    product = get_product(connection, product_id)

    check(
        trade["status"] == "CANCELLED",
        "Trade is CANCELLED"
    )

    check(
        product["status"] == "OFF_SHELF",
        "Product is OFF_SHELF"
    )

    check(
        trade["cancellation_reason"] == reason,
        "Cancellation reason is correct"
    )

    check(
        trade["cancelled_at"] is not None,
        "Cancellation timestamp persisted"
    )

    check(
        trade["completed_at"] is None,
        "Cancelled trade has no completion timestamp"
    )

    check(
        trade["active_product_id"] is None,
        "Active trade unique slot released"
    )

    verify_request_cleared(trade)

    return trade


def create_request(client, trade_id, kind):

    response = negotiate(
        client,
        trade_id,
        kind,
        "request"
    )

    check(
        response["pendingRequestVersion"] is not None,
        "Negotiation request version returned"
    )

    return response["pendingRequestVersion"]


# ==================================================
# N01-N04: 延期、权限与申请版本
# ==================================================

def test_extension(
    connection,
    clients,
    product_id,
    accounts
):

    seller = clients["seller"]
    buyer = clients["buyer_a"]
    outsider = clients["buyer_b"]

    trade_id = create_active_trade(
        connection, clients, product_id, accounts
    )

    initial = get_trade(connection, trade_id)

    negotiate(
        outsider, trade_id,
        "extension", "request",
        expected_status=403
    )

    anonymous = CampusTradeClient("Anonymous")

    try:

        negotiate(
            anonymous, trade_id,
            "extension", "request",
            expected_status=401
        )

    finally:

        anonymous.close()

    response = seller.session.post(
        BASE_URL
        + f"/api/trades/{trade_id}/extension/request",
        timeout=10,
        allow_redirects=False
    )

    check(
        response.status_code == 403,
        "N01: Extension requires CSRF"
    )

    check(
        get_trade(connection, trade_id) == initial,
        "N01: Unauthorized requests made no changes"
    )

    version_a = create_request(
        seller, trade_id, "extension"
    )

    pending = get_trade(connection, trade_id)

    check(
        pending["pending_request_type"] == "EXTENSION"
        and pending["pending_request_by"]
        == accounts["seller"].id,
        "N01: Extension requester persisted"
    )

    check(
        version_a == pending["version"]
        and pending["version"] == initial["version"] + 1,
        "N01: Request version persisted correctly"
    )

    detail = get_my_trade(buyer, product_id)

    check(
        detail["pendingRequestVersion"] == version_a
        and detail["pendingRequestType"] == "EXTENSION",
        "N01: Counterparty sees pending request"
    )

    repeated = create_request(
        seller, trade_id, "extension"
    )

    check(
        repeated == version_a
        and get_trade(connection, trade_id) == pending,
        "N01: Repeated request is idempotent"
    )

    negotiate(
        seller, trade_id,
        "extension", "accept",
        version_a, 403
    )

    negotiate(
        seller, trade_id,
        "extension", "reject",
        version_a, 403
    )

    negotiate(
        buyer, trade_id,
        "extension", "withdraw",
        version_a, 403
    )

    negotiate(
        buyer, trade_id,
        "extension", "request",
        expected_status=409
    )

    # N03: 拒绝原申请

    negotiate(
        buyer, trade_id,
        "extension", "reject",
        version_a
    )

    rejected = get_trade(connection, trade_id)

    verify_request_cleared(rejected)

    check(
        rejected["fulfillment_deadline"]
        == initial["fulfillment_deadline"]
        and rejected["extended_at"] is None,
        "N03: Rejection preserves original deadline"
    )

    # 发起新申请，旧版本不再有效。

    version_b = create_request(
        seller, trade_id, "extension"
    )

    check(
        version_b > version_a,
        "N03: New request receives a new version"
    )

    negotiate(
        buyer, trade_id,
        "extension", "accept",
        version_a, 409
    )

    negotiate(
        seller, trade_id,
        "extension", "withdraw",
        version_b
    )

    verify_request_cleared(
        get_trade(connection, trade_id)
    )

    # 买家发起延期申请。

    version_c = create_request(
        buyer, trade_id, "extension"
    )

    # 单方确认改变交易版本，但不改变申请版本。

    confirmed = confirm(buyer, trade_id)

    pending = get_trade(connection, trade_id)

    check(
        pending["version"] > version_c
        and pending["pending_request_version"] == version_c,
        "N03: Confirmation preserves request identity"
    )

    # N02: 卖家同意延期。

    result = negotiate(
        seller, trade_id,
        "extension", "accept",
        version_c
    )

    extended = get_trade(connection, trade_id)

    check(
        extended["fulfillment_deadline"]
        == initial["fulfillment_deadline"]
        + timedelta(hours=48),
        "N02: Original deadline extended by 48 hours"
    )

    check(
        extended["extended_at"] is not None,
        "N02: Extension timestamp persisted"
    )

    check(
        extended["buyer_confirmed_at"]
        == datetime.fromisoformat(
            confirmed["buyerConfirmedAt"]
        ),
        "N02: Previous confirmation preserved"
    )

    check(
        result["status"] == "IN_PROGRESS"
        and get_product(connection, product_id)["status"]
        == "TRADING",
        "N02: Extension preserves active trade"
    )

    verify_request_cleared(extended)

    # N04: 已成功延期一次，不允许再次延期。

    for participant in [seller, buyer]:

        negotiate(
            participant, trade_id,
            "extension", "request",
            expected_status=409
        )

    negotiate(
        seller, trade_id,
        "extension", "accept",
        version_c, 409
    )

    check(
        get_trade(connection, trade_id) == extended,
        "N04: No repeated extension allowed"
    )


# ==================================================
# N05-N07: 协商取消及重新交易
# ==================================================

def test_cancellation_and_republish(
    connection,
    clients,
    product_id,
    accounts
):

    seller = clients["seller"]
    buyer = clients["buyer_a"]
    next_buyer = clients["buyer_b"]

    trade_id = create_active_trade(
        connection, clients, product_id, accounts
    )

    initial = get_trade(connection, trade_id)

    version = create_request(
        seller, trade_id, "extension"
    )

    negotiate(
        buyer, trade_id,
        "cancellation", "request",
        expected_status=409
    )

    negotiate(
        seller, trade_id,
        "extension", "withdraw",
        version
    )

    version = create_request(
        buyer, trade_id, "cancellation"
    )

    negotiate(
        seller, trade_id,
        "extension", "request",
        expected_status=409
    )

    check(
        get_trade(connection, trade_id)
        ["pending_request_type"] == "CANCELLATION",
        "N05: Negotiation requests are mutually exclusive"
    )

    negotiate(
        buyer, trade_id,
        "cancellation", "accept",
        version, 403
    )

    negotiate(
        seller, trade_id,
        "cancellation", "withdraw",
        version, 403
    )

    negotiate(
        seller, trade_id,
        "cancellation", "reject",
        version
    )

    verify_request_cleared(
        get_trade(connection, trade_id)
    )

    version = create_request(
        buyer, trade_id, "cancellation"
    )

    negotiate(
        buyer, trade_id,
        "cancellation", "withdraw",
        version
    )

    verify_request_cleared(
        get_trade(connection, trade_id)
    )

    # 已确认的一方仍然可以参与协商取消。

    confirmed = confirm(seller, trade_id)

    version = create_request(
        buyer, trade_id, "cancellation"
    )

    before = get_trade(connection, trade_id)

    repeated = create_request(
        buyer, trade_id, "cancellation"
    )

    check(
        repeated == version
        and get_trade(connection, trade_id) == before,
        "N06: Repeated cancellation request is idempotent"
    )

    negotiate(
        seller, trade_id,
        "cancellation", "accept",
        version
    )

    cancelled = verify_cancelled(
        connection, product_id, trade_id,
        "MUTUAL_AGREEMENT"
    )

    check(
        cancelled["seller_confirmed_at"]
        == datetime.fromisoformat(
            confirmed["sellerConfirmedAt"]
        ),
        "N06: Previous confirmation preserved"
    )

    check(
        get_my_trade(seller, product_id) is None
        and get_my_trade(buyer, product_id) is None,
        "N06: Cancelled trade is no longer active"
    )

    old_round = get_round(
        connection, initial["round_id"]
    )

    old_reservations = get_reservations(
        connection, initial["round_id"]
    )

    # N07: 非商品所属用户不能重新上架。

    try:

        next_buyer.publish_product(product_id)

        raise AssertionError(
            "Unauthorized republish succeeded"
        )

    except ApiError as error:

        check(
            error.status == 403,
            "N07: Outsider cannot republish product"
        )

    seller.publish_product(product_id)

    check(
        get_product(connection, product_id)["status"]
        == "PUBLISHED",
        "N07: Seller republished cancelled product"
    )

    # 使用另一名买家建立新的预约轮次。
    # 避免原买家的预约冷却规则干扰测试。

    from test_trade_matching import start_matching

    reservation = next_buyer.reserve(product_id)

    new_round_id = reservation["roundId"]

    check(
        new_round_id != initial["round_id"],
        "N07: Republished product creates a new round"
    )

    invitation = start_matching(
        seller, product_id, new_round_id
    )

    respond(
        next_buyer,
        product_id,
        new_round_id,
        invitation["reservationId"],
        "accept"
    )

    new_trades = query_database(
        connection,
        """
        SELECT *
        FROM trades
        WHERE product_id = %s
          AND status = 'IN_PROGRESS'
        """,
        (product_id,)
    )

    check(
        len(new_trades) == 1,
        "N07: Exactly one new active trade"
    )

    new_trade = new_trades[0]

    check(
        new_trade["id"] != trade_id
        and new_trade["buyer_id"]
        == accounts["buyer_b"].id,
        "N07: New trade has independent identity"
    )

    check(
        get_trade(connection, trade_id) == cancelled,
        "N07: Previous cancelled trade unchanged"
    )

    check(
        get_round(connection, initial["round_id"])
        == old_round,
        "N07: Previous round unchanged"
    )

    check(
        get_reservations(
            connection, initial["round_id"]
        ) == old_reservations,
        "N07: Previous reservation queue not restored"
    )

    confirm(
        buyer, trade_id,
        expected_status=409
    )

    check(
        get_trade(connection, new_trade["id"]) == new_trade,
        "N07: Old trade request cannot modify new trade"
    )


# ==================================================
# N08: 履约完成时清除申请
# ==================================================

def test_completion_clears_request(
    connection,
    clients,
    product_id,
    accounts
):

    seller = clients["seller"]
    buyer = clients["buyer_a"]

    trade_id = create_active_trade(
        connection, clients, product_id, accounts
    )

    version = create_request(
        seller, trade_id, "extension"
    )

    confirm(seller, trade_id)

    check(
        get_trade(connection, trade_id)
        ["pending_request_version"] == version,
        "N08: First confirmation preserves request"
    )

    confirm(buyer, trade_id)

    completed = verify_completed(
        connection, product_id, trade_id
    )

    verify_request_cleared(completed)

    negotiate(
        buyer, trade_id,
        "extension", "accept",
        version, 409
    )

    check(
        get_trade(connection, trade_id) == completed,
        "N08: Completed trade cannot process old request"
    )


# ==================================================
# N09: 定时任务自动取消
# ==================================================

def test_automatic_timeout(
    connection,
    clients,
    product_id,
    accounts
):

    seller = clients["seller"]
    buyer = clients["buyer_a"]

    trade_id = create_active_trade(
        connection, clients, product_id, accounts
    )

    confirmed = confirm(seller, trade_id)

    create_request(
        buyer, trade_id, "cancellation"
    )

    # 将已有时间字段整体向前移动。
    # 保持确认时间及申请时间之间的合法关系。

    execute_update(
        connection,
        """
        UPDATE trades
        SET created_at =
                DATE_SUB(created_at, INTERVAL 73 HOUR),

            seller_confirmed_at =
                DATE_SUB(seller_confirmed_at, INTERVAL 73 HOUR),

            pending_requested_at =
                DATE_SUB(pending_requested_at, INTERVAL 73 HOUR),

            fulfillment_deadline =
                DATE_SUB(fulfillment_deadline, INTERVAL 73 HOUR)

        WHERE id = %s
          AND product_id = %s
          AND status = 'IN_PROGRESS'
        """,
        (trade_id, product_id)
    )

    confirm(
        buyer, trade_id,
        expected_status=409
    )

    wait_until(
        lambda: get_trade(connection, trade_id),
        lambda row: row["status"] == "CANCELLED",
        timeout=30
    )

    cancelled = verify_cancelled(
        connection, product_id, trade_id,
        "TIMEOUT"
    )

    expected_confirmation = (
        datetime.fromisoformat(
            confirmed["sellerConfirmedAt"]
        ) - timedelta(hours=73)
    )

    check(
        cancelled["seller_confirmed_at"]
        == expected_confirmation,
        "N09: Timeout preserves previous confirmation"
    )

    check(
        cancelled["buyer_confirmed_at"] is None,
        "N09: Expired trade rejected new confirmation"
    )

    check(
        cancelled["cancelled_at"]
        >= cancelled["fulfillment_deadline"],
        "N09: Timeout cancellation happened after deadline"
    )

    confirm(
        seller, trade_id,
        expected_status=409
    )

    check(
        get_trade(connection, trade_id) == cancelled,
        "N09: Cancelled trade remains unchanged"
    )


# ==================================================
# N10: 管理员封禁
# ==================================================

def test_account_ban(
    connection,
    clients,
    product_id,
    accounts,
    target
):

    trade_id = create_active_trade(
        connection, clients, product_id, accounts
    )

    admin = clients["admin"]

    create_request(
        clients["seller"],
        trade_id,
        "extension"
    )

    user_id = accounts[target].id

    ban_user(admin, user_id)

    check(
        get_user_status(connection, user_id) == "BANNED",
        "N10: Target account banned"
    )

    cancelled = verify_cancelled(
        connection, product_id, trade_id,
        "ACCOUNT_BANNED"
    )

    unban_user(admin, user_id)

    check(
        get_user_status(connection, user_id) == "ACTIVE",
        "N10: Account restored"
    )

    check(
        get_trade(connection, trade_id) == cancelled,
        "N10: Unban does not restore cancelled trade"
    )

    check(
        get_product(connection, product_id)["status"]
        == "OFF_SHELF",
        "N10: Unban does not republish product"
    )


def test_ban_seller(
    connection, clients, product_id, accounts
):

    test_account_ban(
        connection, clients, product_id,
        accounts, "seller"
    )


def test_ban_buyer(
    connection, clients, product_id, accounts
):

    test_account_ban(
        connection, clients, product_id,
        accounts, "buyer_a"
    )


# ==================================================
# N11: 管理员强制下架
# ==================================================

def test_admin_off_shelf(
    connection,
    clients,
    product_id,
    accounts
):

    trade_id = create_active_trade(
        connection, clients, product_id, accounts
    )

    create_request(
        clients["buyer_a"],
        trade_id,
        "cancellation"
    )

    force_off_shelf(
        clients["admin"], product_id
    )

    verify_cancelled(
        connection, product_id, trade_id,
        "ADMIN_OFF_SHELF"
    )


# ==================================================
# N12: 管理员主动取消
# ==================================================

def test_admin_cancellation(
    connection,
    clients,
    product_id,
    accounts
):

    trade_id = create_active_trade(
        connection, clients, product_id, accounts
    )

    admin = clients["admin"]
    seller = clients["seller"]

    before = get_trade(connection, trade_id)

    admin_cancel(
        seller, trade_id,
        "Unauthorized",
        expected_status=403
    )

    admin_cancel(
        admin, trade_id,
        " ",
        expected_status=400
    )

    admin_cancel(
        admin, trade_id,
        "A" * 256,
        expected_status=400
    )

    anonymous = CampusTradeClient("Anonymous")

    try:

        admin_cancel(
            anonymous, trade_id,
            "Unauthorized",
            expected_status=401
        )

    finally:

        anonymous.close()

    response = admin.session.post(
        BASE_URL + f"/api/admin/trades/{trade_id}/cancel",
        json={"reason": "No CSRF"},
        timeout=10,
        allow_redirects=False
    )

    check(
        response.status_code == 403,
        "N12: Administrator cancellation requires CSRF"
    )

    check(
        get_trade(connection, trade_id) == before,
        "N12: Invalid requests made no changes"
    )

    result = admin_cancel(
        admin, trade_id,
        "  Integration governance test  "
    )

    cancelled = verify_cancelled(
        connection, product_id, trade_id,
        "ADMIN_CANCELLED"
    )

    check(
        result["cancellationDetail"]
        == "Integration governance test"
        and cancelled["cancellation_detail"]
        == "Integration governance test",
        "N12: Administrator reason persisted"
    )

    admin_cancel(
        admin, trade_id,
        "Repeated operation",
        expected_status=409
    )

    check(
        get_trade(connection, trade_id) == cancelled,
        "N12: Repeated admin cancellation rejected"
    )


# ==================================================
# N13: 履约确认与取消并发竞争
# ==================================================

def test_concurrent_terminal_operations(
    connection,
    clients,
    product_id,
    accounts
):

    seller = clients["seller"]
    buyer = clients["buyer_a"]

    trade_id = create_active_trade(
        connection, clients, product_id, accounts
    )

    confirm(seller, trade_id)

    version = create_request(
        buyer, trade_id, "cancellation"
    )

    before = get_trade(connection, trade_id)

    product_before = get_product(
        connection, product_id
    )

    barrier = Barrier(2)

    def worker(action):

        barrier.wait(timeout=5)

        try:

            return 200, action()

        except ApiError as error:

            return error.status, None

    with ThreadPoolExecutor(
        max_workers=2
    ) as executor:

        confirm_future = executor.submit(
            worker,
            lambda: confirm(buyer, trade_id)
        )

        cancel_future = executor.submit(
            worker,
            lambda: negotiate(
                seller, trade_id,
                "cancellation", "accept",
                version
            )
        )

        confirm_status, _ = confirm_future.result(
            timeout=20
        )

        cancel_status, _ = cancel_future.result(
            timeout=20
        )

    check(
        sorted([confirm_status, cancel_status])
        == [200, 409],
        "N13: Only one terminal operation succeeds"
    )

    final = get_trade(connection, trade_id)

    if confirm_status == 200:

        verify_completed(
            connection, product_id, trade_id
        )

        verify_request_cleared(final)

    else:

        verify_cancelled(
            connection, product_id, trade_id,
            "MUTUAL_AGREEMENT"
        )

        check(
            final["buyer_confirmed_at"] is None,
            "N13: Losing confirmation made no changes"
        )

    check(
        final["version"] == before["version"] + 1,
        "N13: Trade terminal state updated exactly once"
    )

    check(
        get_product(connection, product_id)["version"]
        == product_before["version"] + 1,
        "N13: Product terminal state updated exactly once"
    )


# ==================================================
# N14: 真实取消事务回滚
# ==================================================

def test_cancellation_rollback(
    connection,
    clients,
    product_id,
    accounts
):

    seller = clients["seller"]
    buyer = clients["buyer_a"]

    trade_id = create_active_trade(
        connection, clients, product_id, accounts
    )

    confirm(seller, trade_id)

    version = create_request(
        buyer, trade_id, "cancellation"
    )

    # 制造数据库更新阶段的失败，而不是 Java 整数溢出。
    # 使用临时行锁阻塞商品记录，再通过另一个连接
    # 执行测试会引入额外的环境依赖。
    #
    # 因此本场景选择验证治理事务的实际回滚：
    # 将交易版本设置为 INT 最大值，封禁账户后，
    # 公共取消逻辑会抛出整数溢出异常。
    # 此前已经执行的账户状态 UPDATE 必须回滚。

    original = get_trade(connection, trade_id)

    original_version = original["version"]

    user_id = accounts["buyer_a"].id

    execute_update(
        connection,
        """
        UPDATE trades
        SET version = 2147483647
        WHERE id = %s
          AND product_id = %s
          AND status = 'IN_PROGRESS'
        """,
        (trade_id, product_id)
    )

    before = get_trade(connection, trade_id)

    product_before = get_product(
        connection, product_id
    )

    try:

        ban_user(
            clients["admin"],
            user_id,
            expected_status=500
        )

        check(
            get_user_status(connection, user_id) == "ACTIVE",
            "N14: Failed governance rolled back account ban"
        )

        check(
            get_trade(connection, trade_id) == before,
            "N14: Failed governance preserved trade"
        )

        check(
            get_product(connection, product_id)
            == product_before,
            "N14: Failed governance preserved product"
        )

        check(
            before["pending_request_version"] == version,
            "N14: Pending request preserved"
        )

    finally:

        execute_update(
            connection,
            """
            UPDATE trades
            SET version = %s
            WHERE id = %s
              AND product_id = %s
            """,
            (
                original_version,
                trade_id,
                product_id
            )
        )

    negotiate(
        seller, trade_id,
        "cancellation", "accept",
        version
    )

    cancelled = verify_cancelled(
        connection, product_id, trade_id,
        "MUTUAL_AGREEMENT"
    )

    check(
        cancelled["seller_confirmed_at"]
        == original["seller_confirmed_at"],
        "N14: Earlier confirmation preserved"
    )


# ==================================================
# 主程序
# ==================================================

def main():

    password = getpass(
        "Test database app password: "
    )

    scenarios = [
        ("N01-N04: Extension", test_extension),

        (
            "N05-N07: Cancellation and republish",
            test_cancellation_and_republish
        ),

        (
            "N08: Completion clears request",
            test_completion_clears_request
        ),

        ("N09: Automatic timeout", test_automatic_timeout),

        ("N10: Ban seller", test_ban_seller),

        ("N10: Ban buyer", test_ban_buyer),

        ("N11: Admin off-shelf", test_admin_off_shelf),

        ("N12: Admin cancellation", test_admin_cancellation),

        (
            "N13: Concurrent terminal operations",
            test_concurrent_terminal_operations
        ),

        ("N14: Governance rollback", test_cancellation_rollback),
    ]

    for index, (name, test_function) in enumerate(
        scenarios, start=1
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
        "ALL 14 TRADE NEGOTIATION TEST GROUPS PASSED"
    )

    print("=" * 60)


if __name__ == "__main__":
    main()