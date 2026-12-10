from concurrent.futures import ThreadPoolExecutor
from threading import Barrier
from getpass import getpass

from client import ApiError

from test_reservation import (
    check,
    query_database,
)

from test_trade_response import (
    run_scenario,
    get_product,
    get_user_status,
)

from test_trade_fulfillment import (
    create_active_trade,
    get_trade,
    execute_update,
    confirm,
)

from test_trade_negotiation import (
    create_request,
    negotiate,
    admin_cancel,
    verify_cancelled,
)

from test_reservation_security import (
    ban_user,
    unban_user,
)


FAILURE_MARKER = "DAY33_INJECT_CANCEL_FAILURE"


def verify_trigger(connection):

    rows = query_database(
        connection,
        """
        SELECT TRIGGER_NAME
        FROM information_schema.TRIGGERS
        WHERE TRIGGER_SCHEMA = DATABASE()
          AND TRIGGER_NAME = 'ct_it_cancel_failure'
        """
    )

    # 触发器元数据是否可见取决于数据库账户权限。
    if not rows:
        print(
            "[INFO] Trigger metadata not visible. "
            "Ensure the trigger exists in campustrade_test."
        )


def set_failure_marker(
    connection,
    product_id,
):

    product = get_product(
        connection,
        product_id,
    )

    execute_update(
        connection,
        """
        UPDATE products
        SET description = %s
        WHERE id = %s
          AND status = 'TRADING'
        """,
        (
            FAILURE_MARKER,
            product_id,
        ),
    )

    return product["description"]


def restore_description(
    connection,
    product_id,
    description,
):

    execute_update(
        connection,
        """
        UPDATE products
        SET description = %s
        WHERE id = %s
          AND description = %s
        """,
        (
            description,
            product_id,
            FAILURE_MARKER,
        ),
    )


def create_extra_product(
    connection,
    clients,
    accounts,
):

    seller = clients["seller"]

    product_id = seller.create_product({
        "title": "IT Day33 additional product",
        "description": "Multi-product governance test",
        "price": 99.00,
        "category": "OTHER",
        "conditionLevel": "GOOD",
    })

    try:

        seller.publish_product(product_id)

        trade_id = create_active_trade(
            connection,
            clients,
            product_id,
            accounts,
        )

        return product_id, trade_id

    except Exception:

        print(
            "[INFO] Extra product retained:",
            product_id,
        )

        raise


def cleanup_extra_product(
    connection,
    product_id,
    seller_id,
):

    connection.rollback()

    try:

        with connection.cursor() as cursor:

            cursor.execute(
                """
                SELECT id
                FROM products
                WHERE id = %s
                  AND seller_id = %s
                  AND title = 'IT Day33 additional product'
                FOR UPDATE
                """,
                (
                    product_id,
                    seller_id,
                ),
            )

            if cursor.fetchone() is None:
                raise RuntimeError(
                    "Extra product ownership check failed"
                )

            cursor.execute(
                """
                SELECT id
                FROM reservation_rounds
                WHERE product_id = %s
                ORDER BY id
                FOR UPDATE
                """,
                (product_id,),
            )

            rounds = cursor.fetchall()

            for row in rounds:

                round_id = row["id"]

                cursor.execute(
                    """
                    DELETE FROM trades
                    WHERE round_id = %s
                    """,
                    (round_id,),
                )

                cursor.execute(
                    """
                    DELETE FROM reservation_draw_entries
                    WHERE round_id = %s
                    """,
                    (round_id,),
                )

                cursor.execute(
                    """
                    DELETE FROM reservation_draws
                    WHERE round_id = %s
                    """,
                    (round_id,),
                )

                cursor.execute(
                    """
                    DELETE FROM product_reservations
                    WHERE round_id = %s
                    """,
                    (round_id,),
                )

                cursor.execute(
                    """
                    DELETE FROM reservation_rounds
                    WHERE id = %s
                    """,
                    (round_id,),
                )

            cursor.execute(
                """
                DELETE FROM product_images
                WHERE product_id = %s
                """,
                (product_id,),
            )

            cursor.execute(
                """
                DELETE FROM products
                WHERE id = %s
                  AND seller_id = %s
                """,
                (
                    product_id,
                    seller_id,
                ),
            )

            if cursor.rowcount != 1:
                raise RuntimeError(
                    "Extra product cleanup failed"
                )

        connection.commit()

        print("[PASS] Extra product cleaned up")

    except Exception:

        connection.rollback()
        raise


def test_second_update_rollback(
    connection,
    clients,
    product_id,
    accounts,
):

    verify_trigger(connection)

    seller = clients["seller"]
    buyer = clients["buyer_a"]

    trade_id = create_active_trade(
        connection,
        clients,
        product_id,
        accounts,
    )

    confirm(seller, trade_id)

    version = create_request(
        buyer,
        trade_id,
        "cancellation",
    )

    description = set_failure_marker(
        connection,
        product_id,
    )

    try:

        trade_before = get_trade(
            connection,
            trade_id,
        )

        product_before = get_product(
            connection,
            product_id,
        )

        negotiate(
            seller,
            trade_id,
            "cancellation",
            "accept",
            version,
            expected_status=500,
        )

        check(
            get_trade(
                connection,
                trade_id,
            ) == trade_before,
            "R01: Trade update completely rolled back",
        )

        check(
            get_product(
                connection,
                product_id,
            ) == product_before,
            "R01: Product remains unchanged",
        )

        check(
            trade_before["seller_confirmed_at"]
            is not None,
            "R01: Earlier confirmation preserved",
        )

        check(
            trade_before["pending_request_version"]
            == version,
            "R01: Pending request preserved",
        )

    finally:

        restore_description(
            connection,
            product_id,
            description,
        )

    negotiate(
        seller,
        trade_id,
        "cancellation",
        "accept",
        version,
    )

    verify_cancelled(
        connection,
        product_id,
        trade_id,
        "MUTUAL_AGREEMENT",
    )

    print(
        "[PASS] R01: Second SQL failure rollback"
    )


def test_multi_product_rollback(
    connection,
    clients,
    product_id,
    accounts,
):

    seller = clients["seller"]
    buyer = clients["buyer_a"]
    admin = clients["admin"]

    seller_id = accounts["seller"].id

    first_trade_id = create_active_trade(
        connection,
        clients,
        product_id,
        accounts,
    )

    second_product_id, second_trade_id = (
        create_extra_product(
            connection,
            clients,
            accounts,
        )
    )

    check(
        product_id < second_product_id,
        "Products are ordered by ID",
    )

    confirm(
        seller,
        first_trade_id,
    )

    create_request(
        buyer,
        second_trade_id,
        "extension",
    )

    description = set_failure_marker(
        connection,
        second_product_id,
    )

    try:

        first_trade_before = get_trade(
            connection,
            first_trade_id,
        )

        second_trade_before = get_trade(
            connection,
            second_trade_id,
        )

        first_product_before = get_product(
            connection,
            product_id,
        )

        second_product_before = get_product(
            connection,
            second_product_id,
        )

        ban_user(
            admin,
            seller_id,
            expected_status=500,
        )

        check(
            get_user_status(
                connection,
                seller_id,
            ) == "ACTIVE",
            "R02: Account ban rolled back",
        )

        check(
            get_trade(
                connection,
                first_trade_id,
            ) == first_trade_before,
            "R02: First trade cancellation rolled back",
        )

        check(
            get_product(
                connection,
                product_id,
            ) == first_product_before,
            "R02: First product off-shelf rolled back",
        )

        check(
            get_trade(
                connection,
                second_trade_id,
            ) == second_trade_before,
            "R02: Second trade cancellation rolled back",
        )

        check(
            get_product(
                connection,
                second_product_id,
            ) == second_product_before,
            "R02: Second product unchanged",
        )

    finally:

        restore_description(
            connection,
            second_product_id,
            description,
        )

    ban_user(
        admin,
        seller_id,
    )

    check(
        get_user_status(
            connection,
            seller_id,
        ) == "BANNED",
        "R02: Account banned after fault removed",
    )

    verify_cancelled(
        connection,
        product_id,
        first_trade_id,
        "ACCOUNT_BANNED",
    )

    verify_cancelled(
        connection,
        second_product_id,
        second_trade_id,
        "ACCOUNT_BANNED",
    )

    unban_user(
        admin,
        seller_id,
    )

    cleanup_extra_product(
        connection,
        second_product_id,
        seller_id,
    )

    print(
        "[PASS] R02: Multi-product governance atomicity"
    )


def test_concurrent_governance(
    connection,
    clients,
    product_id,
    accounts,
):

    from client import CampusTradeClient

    seller_id = accounts["seller"].id

    first_trade_id = create_active_trade(
        connection,
        clients,
        product_id,
        accounts,
    )

    second_product_id, second_trade_id = (
        create_extra_product(
            connection,
            clients,
            accounts,
        )
    )

    before = {}

    for pid, tid in [
        (product_id, first_trade_id),
        (second_product_id, second_trade_id),
    ]:

        before[tid] = (
            get_trade(connection, tid),
            get_product(connection, pid),
        )

    admin_a = clients["admin"]

    admin_b = CampusTradeClient(
        "Concurrent admin"
    )

    account = accounts["admin"]

    admin_b.login(
        account.email,
        account.password,
    )

    barrier = Barrier(2)

    def worker(action):

        barrier.wait(timeout=10)

        try:

            action()

            return 200

        except ApiError as error:

            return error.status

    try:

        with ThreadPoolExecutor(
            max_workers=2
        ) as executor:

            ban_future = executor.submit(
                worker,
                lambda: ban_user(
                    admin_a,
                    seller_id,
                ),
            )

            cancel_future = executor.submit(
                worker,
                lambda: admin_cancel(
                    admin_b,
                    second_trade_id,
                    "Day33 concurrent governance",
                ),
            )

            ban_status = ban_future.result(
                timeout=60
            )

            cancel_status = cancel_future.result(
                timeout=60
            )

        check(
            ban_status == 200,
            "R03: Account ban succeeded",
        )

        check(
            cancel_status in (200, 409),
            "R03: Concurrent cancellation resolved",
        )

        check(
            get_user_status(
                connection,
                seller_id,
            ) == "BANNED",
            "R03: Account is BANNED",
        )

        for pid, tid in [
            (product_id, first_trade_id),
            (second_product_id, second_trade_id),
        ]:

            trade = get_trade(
                connection,
                tid,
            )

            product = get_product(
                connection,
                pid,
            )

            previous_trade, previous_product = (
                before[tid]
            )

            check(
                trade["status"] == "CANCELLED"
                and product["status"] == "OFF_SHELF",
                f"R03: Trade {tid} state is consistent",
            )

            check(
                trade["version"]
                == previous_trade["version"] + 1,
                f"R03: Trade {tid} updated exactly once",
            )

            check(
                product["version"]
                == previous_product["version"] + 1,
                f"R03: Product {pid} updated exactly once",
            )

            check(
                trade["pending_request_type"] is None,
                f"R03: Trade {tid} has no pending request",
            )

            expected_reason = (
                "ADMIN_CANCELLED"
                if (
                    tid == second_trade_id
                    and cancel_status == 200
                )
                else "ACCOUNT_BANNED"
            )

            check(
                trade["cancellation_reason"]
                == expected_reason,
                f"R03: Trade {tid} cancellation reason correct",
            )

        unban_user(
            admin_a,
            seller_id,
        )

    finally:

        admin_b.close()

    cleanup_extra_product(
        connection,
        second_product_id,
        seller_id,
    )

    print(
        "[PASS] R03: Concurrent multi-product governance"
    )


def main():

    password = getpass(
        "Test database app password: "
    )

    scenarios = [
        (
            "R01: Second update rollback",
            test_second_update_rollback,
        ),
        (
            "R02: Multi-product rollback",
            test_multi_product_rollback,
        ),
        (
            "R03: Concurrent governance",
            test_concurrent_governance,
        ),
    ]

    for name, test_function in scenarios:

        run_scenario(
            name,
            test_function,
            password,
        )

    print("\n" + "=" * 60)
    print("ALL 3 FINAL TRANSACTION TEST GROUPS PASSED")
    print("=" * 60)


if __name__ == "__main__":
    main()