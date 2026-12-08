from concurrent.futures import ThreadPoolExecutor
from threading import Barrier
from getpass import getpass
from datetime import datetime

from client import CampusTradeClient, BASE_URL

from test_reservation import (
    check,
    query_database,
)

from test_trade_response import (
    run_scenario,
    prepare_matching,
    respond,
    get_product,
    get_trades,
)

from test_trade_query import get_my_trade


CONTACT_URL = "/api/auth/me/contact"


# ==================================================
# HTTP 辅助方法
# ==================================================

def get_contact(client, expected_status=200):

    return client.request(
        "GET",
        CONTACT_URL,
        expected_status=expected_status
    )


def set_contact(
    client,
    contact_type,
    contact_value,
    expected_status=200
):

    return client.request(
        "PUT",
        CONTACT_URL,
        json={
            "contactType": contact_type,
            "contactValue": contact_value
        },
        expected_status=expected_status
    )


def clear_contact(client):

    return client.request(
        "DELETE",
        CONTACT_URL
    )


def confirm(
    client,
    trade_id,
    expected_status=200
):

    return client.request(
        "POST",
        f"/api/trades/{trade_id}/confirm",
        expected_status=expected_status
    )


# ==================================================
# 数据库辅助方法
# ==================================================

def get_trade(connection, trade_id):

    rows = query_database(
        connection,
        """
        SELECT *
        FROM trades
        WHERE id = %s
        """,
        (trade_id,)
    )

    check(
        len(rows) == 1,
        "Exactly one trade record exists"
    )

    return rows[0]


def get_user_contact(connection, user_id):

    return query_database(
        connection,
        """
        SELECT contact_type, contact_value
        FROM users
        WHERE id = %s
        """,
        (user_id,)
    )[0]


def execute_update(
    connection,
    sql,
    params
):

    connection.rollback()

    try:

        with connection.cursor() as cursor:

            cursor.execute(sql, params)

            check(
                cursor.rowcount == 1,
                "Test database update affected one row"
            )

        connection.commit()

    except Exception:

        connection.rollback()
        raise


# ==================================================
# 建立正式交易
# ==================================================

def create_active_trade(
    connection,
    clients,
    product_id,
    accounts
):

    round_id, queue = prepare_matching(
        connection,
        clients,
        product_id,
        buyer_count=1
    )

    winner = queue[0]

    check(
        winner["buyer_id"]
        == accounts["buyer_a"].id,
        "Buyer A received invitation"
    )

    respond(
        clients["buyer_a"],
        product_id,
        round_id,
        winner["id"],
        "accept"
    )

    trades = get_trades(
        connection,
        round_id
    )

    check(
        len(trades) == 1,
        "Exactly one formal trade created"
    )

    trade = trades[0]

    check(
        trade["status"] == "IN_PROGRESS",
        "Trade is IN_PROGRESS"
    )

    check(
        get_product(
            connection,
            product_id
        )["status"] == "TRADING",
        "Product is TRADING"
    )

    check(
        trade["seller_confirmed_at"] is None
        and trade["buyer_confirmed_at"] is None
        and trade["completed_at"] is None,
        "Initial confirmation timestamps are empty"
    )

    return trade["id"]


def verify_completed(
    connection,
    product_id,
    trade_id
):

    trade = get_trade(
        connection,
        trade_id
    )

    product = get_product(
        connection,
        product_id
    )

    check(
        trade["status"] == "COMPLETED",
        "Trade is COMPLETED"
    )

    check(
        product["status"] == "SOLD",
        "Product is SOLD"
    )

    check(
        trade["seller_confirmed_at"] is not None,
        "Seller confirmation persisted"
    )

    check(
        trade["buyer_confirmed_at"] is not None,
        "Buyer confirmation persisted"
    )

    check(
        trade["completed_at"] is not None,
        "Completion timestamp persisted"
    )

    check(
        trade["completed_at"]
        >= trade["seller_confirmed_at"]
        and trade["completed_at"]
        >= trade["buyer_confirmed_at"],
        "Completion timestamp is valid"
    )

    check(
        trade["active_product_id"] is None,
        "Active product unique slot released"
    )

    return trade


# ==================================================
# F01-F03: 联系方式管理与安全
# ==================================================

def test_contact_management(
    connection,
    clients,
    product_id,
    accounts
):

    seller = clients["seller"]
    buyer = clients["buyer_a"]

    seller_id = accounts["seller"].id

    # F01: 初始联系方式为空

    result = get_contact(seller)

    check(
        result["contactType"] is None
        and result["contactValue"] is None,
        "F01: Initial contact is empty"
    )

    # 设置 QQ

    result = set_contact(
        seller,
        " qq ",
        " 123456789 "
    )

    check(
        result["contactType"] == "QQ"
        and result["contactValue"] == "123456789",
        "F01: QQ contact normalized"
    )

    database_contact = get_user_contact(
        connection,
        seller_id
    )

    check(
        database_contact["contact_type"] == "QQ"
        and database_contact["contact_value"]
        == "123456789",
        "F01: QQ contact persisted"
    )

    check(
        get_contact(seller) == result,
        "F01: Contact can be queried"
    )

    # 替换为微信

    result = set_contact(
        seller,
        "WECHAT",
        "campus_seller"
    )

    check(
        result["contactType"] == "WECHAT"
        and result["contactValue"] == "campus_seller",
        "F01: Contact replaced with WeChat"
    )

    # 重复设置

    repeated = set_contact(
        seller,
        "WECHAT",
        "campus_seller"
    )

    check(
        repeated == result,
        "F01: Repeated contact update succeeds"
    )

    # 替换为邮箱

    result = set_contact(
        seller,
        "EMAIL",
        "seller-contact@example.com"
    )

    check(
        get_contact(seller) == result,
        "F01: Email contact can be queried"
    )

    # 检查账户隔离

    result = get_contact(buyer)

    check(
        result["contactType"] is None
        and result["contactValue"] is None,
        "F01: Buyer contact is independent"
    )

    # 清除及重复清除

    for _ in range(2):

        result = clear_contact(seller)

        check(
            result["contactType"] is None
            and result["contactValue"] is None,
            "F01: Clear contact succeeds"
        )

    database_contact = get_user_contact(
        connection,
        seller_id
    )

    check(
        database_contact["contact_type"] is None
        and database_contact["contact_value"] is None,
        "F01: Contact cleared in database"
    )

    # F02: 非法联系方式

    invalid_contacts = [
        ("UNKNOWN", "123456"),
        ("QQ", "012345678"),
        ("QQ", "abc123"),
        ("EMAIL", "invalid-email"),
        ("WECHAT", "campus user"),
        ("WECHAT", "A" * 65),
        ("WECHAT", ""),
        ("", "123456"),
    ]

    for contact_type, contact_value in invalid_contacts:

        set_contact(
            seller,
            contact_type,
            contact_value,
            expected_status=400
        )

    check(
        get_user_contact(
            connection,
            seller_id
        ) == database_contact,
        "F02: Invalid requests did not modify database"
    )

    # F03: 未登录访问

    anonymous = CampusTradeClient("Anonymous")

    try:

        get_contact(
            anonymous,
            expected_status=401
        )

        set_contact(
            anonymous,
            "QQ",
            "123456789",
            expected_status=401
        )

        anonymous.request(
            "DELETE",
            CONTACT_URL,
            expected_status=401
        )

    finally:

        anonymous.close()

    # 已登录，但不携带 CSRF Token。

    response = seller.session.put(
        BASE_URL + CONTACT_URL,
        json={
            "contactType": "QQ",
            "contactValue": "123456789"
        },
        timeout=10,
        allow_redirects=False
    )

    check(
        response.status_code == 403,
        "F03: Contact update requires CSRF"
    )

    response = seller.session.delete(
        BASE_URL + CONTACT_URL,
        timeout=10,
        allow_redirects=False
    )

    check(
        response.status_code == 403,
        "F03: Contact deletion requires CSRF"
    )

    check(
        get_user_contact(
            connection,
            seller_id
        ) == database_contact,
        "F03: Unauthorized requests made no changes"
    )


# ==================================================
# F04-F06, F08-F10, F14
# 联系方式隔离、卖家先确认及正常完成
# ==================================================

def test_seller_first(
    connection,
    clients,
    product_id,
    accounts
):

    seller = clients["seller"]
    buyer = clients["buyer_a"]
    outsider = clients["buyer_b"]

    set_contact(
        seller,
        "WECHAT",
        "campus_seller"
    )

    set_contact(
        buyer,
        "QQ",
        "123456789"
    )

    check(
        get_my_trade(
            seller,
            product_id
        ) is None,
        "F04: No formal trade before matching"
    )

    trade_id = create_active_trade(
        connection,
        clients,
        product_id,
        accounts
    )

    seller_detail = get_my_trade(
        seller,
        product_id
    )

    buyer_detail = get_my_trade(
        buyer,
        product_id
    )

    check(
        seller_detail["counterpartyContactType"] == "QQ"
        and seller_detail["counterpartyContactValue"]
        == "123456789",
        "F04: Seller sees buyer contact"
    )

    check(
        buyer_detail["counterpartyContactType"]
        == "WECHAT"
        and buyer_detail["counterpartyContactValue"]
        == "campus_seller",
        "F04: Buyer sees seller contact"
    )

    check(
        get_my_trade(
            outsider,
            product_id
        ) is None,
        "F04: Outsider cannot obtain trade contact"
    )

    # F05: 实时联系方式

    set_contact(
        seller,
        "EMAIL",
        "new-contact@example.com"
    )

    detail = get_my_trade(
        buyer,
        product_id
    )

    check(
        detail["counterpartyContactType"] == "EMAIL"
        and detail["counterpartyContactValue"]
        == "new-contact@example.com",
        "F05: Updated contact is visible"
    )

    clear_contact(seller)

    detail = get_my_trade(
        buyer,
        product_id
    )

    check(
        detail["counterpartyContactType"] is None
        and detail["counterpartyContactValue"] is None,
        "F05: Cleared contact is no longer visible"
    )

    # F10: 非参与者及匿名确认

    initial = get_trade(
        connection,
        trade_id
    )

    confirm(
        outsider,
        trade_id,
        expected_status=403
    )

    anonymous = CampusTradeClient("Anonymous")

    try:

        confirm(
            anonymous,
            trade_id,
            expected_status=401
        )

    finally:

        anonymous.close()

    response = seller.session.post(
        BASE_URL
        + f"/api/trades/{trade_id}/confirm",
        timeout=10,
        allow_redirects=False
    )

    check(
        response.status_code == 403,
        "F10: Confirmation requires CSRF"
    )

    check(
        get_trade(
            connection,
            trade_id
        ) == initial,
        "F10: Unauthorized confirmation made no changes"
    )

    # F06: 卖家先确认

    result = confirm(
        seller,
        trade_id
    )

    check(
        result["status"] == "IN_PROGRESS",
        "F06: Single confirmation keeps trade active"
    )

    check(
        result["sellerConfirmedAt"] is not None
        and result["buyerConfirmedAt"] is None
        and result["completedAt"] is None,
        "F06: Only seller is confirmed"
    )

    first = get_trade(
        connection,
        trade_id
    )

    check(
        first["seller_confirmed_at"]
        == datetime.fromisoformat(
            result["sellerConfirmedAt"]
        ),
        "F06: Confirmation timestamp persisted"
    )

    check(
        first["version"] == initial["version"] + 1,
        "F06: Trade version increased once"
    )

    check(
        get_product(
            connection,
            product_id
        )["status"] == "TRADING",
        "F06: Product remains TRADING"
    )

    detail = get_my_trade(
        buyer,
        product_id
    )

    check(
        detail["sellerConfirmedAt"]
        == result["sellerConfirmedAt"],
        "F06: Buyer can see seller confirmation"
    )

    # F08: 重复确认

    repeated = confirm(
        seller,
        trade_id
    )

    check(
        repeated["sellerConfirmedAt"]
        == result["sellerConfirmedAt"],
        "F08: Original confirmation time preserved"
    )

    check(
        get_trade(
            connection,
            trade_id
        ) == first,
        "F08: Repeated confirmation did not update row"
    )

    # F09: 买家确认后完成交易

    old_product = get_product(
        connection,
        product_id
    )

    result = confirm(
        buyer,
        trade_id
    )

    check(
        result["status"] == "COMPLETED",
        "F09: Second confirmation completes trade"
    )

    completed = verify_completed(
        connection,
        product_id,
        trade_id
    )

    check(
        completed["version"]
        == initial["version"] + 2,
        "F09: Exactly two trade updates"
    )

    completed_product = get_product(
        connection,
        product_id
    )

    check(
        completed_product["version"]
        == old_product["version"] + 1,
        "F09: Product version increased once"
    )

    # F14: 完成后重复确认

    for participant in [seller, buyer]:

        retry = confirm(
            participant,
            trade_id
        )

        check(
            retry["status"] == "COMPLETED"
            and retry["completedAt"]
            == result["completedAt"],
            "F14: Completed confirmation is idempotent"
        )

        check(
            "counterpartyContactValue" not in retry,
            "F14: Confirmation response exposes no contact"
        )

        check(
            get_my_trade(
                participant,
                product_id
            ) is None,
            "F14: Completed trade not exposed as active"
        )

    check(
        get_trade(
            connection,
            trade_id
        ) == completed,
        "F14: Completed trade remained unchanged"
    )

    check(
        get_product(
            connection,
            product_id
        ) == completed_product,
        "F14: Sold product remained unchanged"
    )

    confirm(
        outsider,
        trade_id,
        expected_status=403
    )


# ==================================================
# F07: 买家先确认
# ==================================================

def test_buyer_first(
    connection,
    clients,
    product_id,
    accounts
):

    trade_id = create_active_trade(
        connection,
        clients,
        product_id,
        accounts
    )

    buyer = clients["buyer_a"]
    seller = clients["seller"]

    first = confirm(
        buyer,
        trade_id
    )

    check(
        first["status"] == "IN_PROGRESS"
        and first["buyerConfirmedAt"] is not None
        and first["sellerConfirmedAt"] is None,
        "F07: Buyer can confirm first"
    )

    result = confirm(
        seller,
        trade_id
    )

    check(
        result["status"] == "COMPLETED",
        "F07: Seller completes the trade"
    )

    completed = verify_completed(
        connection,
        product_id,
        trade_id
    )

    check(
        completed["buyer_confirmed_at"]
        == datetime.fromisoformat(
            first["buyerConfirmedAt"]
        ),
        "F07: First buyer confirmation preserved"
    )


# ==================================================
# F11: 履约超时
# ==================================================

def test_expired_confirmation(
    connection,
    clients,
    product_id,
    accounts
):

    from test_reservation import wait_until

    trade_id = create_active_trade(
        connection,
        clients,
        product_id,
        accounts
    )

    execute_update(
        connection,
        """
        UPDATE trades
        SET created_at =
                DATE_SUB(NOW(3), INTERVAL 73 HOUR),
            fulfillment_deadline =
                DATE_SUB(NOW(3), INTERVAL 1 HOUR)
        WHERE id = %s
          AND product_id = %s
          AND status = 'IN_PROGRESS'
        """,
        (trade_id, product_id)
    )

    confirm(
        clients["seller"],
        trade_id,
        expected_status=409
    )

    confirm(
        clients["buyer_a"],
        trade_id,
        expected_status=409
    )

    trade = wait_until(
        lambda: get_trade(connection, trade_id),
        lambda row: row["status"] == "CANCELLED",
        timeout=30
    )

    check(
        trade["seller_confirmed_at"] is None
        and trade["buyer_confirmed_at"] is None,
        "F11: Expired trade rejects new confirmations"
    )

    check(
        trade["cancellation_reason"] == "TIMEOUT",
        "F11: Expired trade cancelled automatically"
    )

    check(
        get_product(connection, product_id)["status"]
        == "OFF_SHELF",
        "F11: Expired product is OFF_SHELF"
    )


# ==================================================
# F12: 并发确认
# ==================================================

def test_concurrent_confirmation(
    connection,
    clients,
    product_id,
    accounts
):

    trade_id = create_active_trade(
        connection,
        clients,
        product_id,
        accounts
    )

    before = get_trade(
        connection,
        trade_id
    )

    product_before = get_product(
        connection,
        product_id
    )

    barrier = Barrier(2)

    def worker(client):

        barrier.wait(timeout=5)

        return confirm(
            client,
            trade_id
        )

    with ThreadPoolExecutor(
        max_workers=2
    ) as executor:

        seller_future = executor.submit(
            worker,
            clients["seller"]
        )

        buyer_future = executor.submit(
            worker,
            clients["buyer_a"]
        )

        seller_result = seller_future.result(
            timeout=20
        )

        buyer_result = buyer_future.result(
            timeout=20
        )

    statuses = sorted([
        seller_result["status"],
        buyer_result["status"]
    ])

    check(
        statuses == [
            "COMPLETED",
            "IN_PROGRESS"
        ],
        "F12: Both concurrent requests succeeded"
    )

    completed = verify_completed(
        connection,
        product_id,
        trade_id
    )

    check(
        completed["version"]
        == before["version"] + 2,
        "F12: No confirmation update lost"
    )

    check(
        get_product(
            connection,
            product_id
        )["version"]
        == product_before["version"] + 1,
        "F12: Product completed exactly once"
    )


# ==================================================
# F13: 真实数据库事务回滚
# ==================================================

def test_transaction_rollback(
    connection,
    clients,
    product_id,
    accounts
):

    trade_id = create_active_trade(
        connection,
        clients,
        product_id,
        accounts
    )

    seller = clients["seller"]
    buyer = clients["buyer_a"]

    # 卖家首先正常确认。

    confirm(
        seller,
        trade_id
    )

    original_product = get_product(
        connection,
        product_id
    )

    original_version = original_product["version"]

    # INT 有符号整数的最大值。
    # 让商品状态更新中的 version + 1 发生溢出。
    # 只操作本次创建的测试商品，不修改表结构。

    execute_update(
        connection,
        """
        UPDATE products
        SET version = 2147483647
        WHERE id = %s
          AND seller_id = %s
          AND status = 'TRADING'
        """,
        (
            product_id,
            accounts["seller"].id
        )
    )

    trade_before = get_trade(
        connection,
        trade_id
    )

    product_before = get_product(
        connection,
        product_id
    )

    try:

        # 此次确认应先更新交易，再更新商品。
        # 商品更新发生溢出，整个事务必须回滚。

        confirm(
            buyer,
            trade_id,
            expected_status=500
        )

        trade_after = get_trade(
            connection,
            trade_id
        )

        product_after = get_product(
            connection,
            product_id
        )

        check(
            trade_after == trade_before,
            "F13: Trade update rolled back"
        )

        check(
            product_after == product_before,
            "F13: Product row unchanged"
        )

        check(
            trade_after["status"] == "IN_PROGRESS"
            and trade_after["buyer_confirmed_at"] is None
            and trade_after["completed_at"] is None,
            "F13: Failed confirmation left no partial state"
        )

        check(
            trade_after["seller_confirmed_at"]
            is not None,
            "F13: Earlier committed confirmation preserved"
        )

    finally:

        # 恢复商品版本，避免留下人为制造的异常数据。

        connection.rollback()

        execute_update(
            connection,
            """
            UPDATE products
            SET version = %s
            WHERE id = %s
              AND seller_id = %s
            """,
            (
                original_version,
                product_id,
                accounts["seller"].id
            )
        )

    # 消除故障后，原确认请求应能正常重试。

    result = confirm(
        buyer,
        trade_id
    )

    check(
        result["status"] == "COMPLETED",
        "F13: Confirmation succeeds after fault removal"
    )

    verify_completed(
        connection,
        product_id,
        trade_id
    )


# ==================================================
# 主程序
# ==================================================

def main():

    password = getpass(
        "Test database app password: "
    )

    scenarios = [
        (
            "F01-F03: Contact management and security",
            test_contact_management
        ),
        (
            "F04-F06/F08-F10/F14: Seller-first fulfillment",
            test_seller_first
        ),
        (
            "F07: Buyer-first fulfillment",
            test_buyer_first
        ),
        (
            "F11: Expired confirmation",
            test_expired_confirmation
        ),
        (
            "F12: Concurrent confirmation",
            test_concurrent_confirmation
        ),
        (
            "F13: Real transaction rollback",
            test_transaction_rollback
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
        "ALL 14 TRADE FULFILLMENT TEST GROUPS PASSED"
    )

    print("=" * 60)


if __name__ == "__main__":
    main()