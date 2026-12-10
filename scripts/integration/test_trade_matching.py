
from datetime import datetime

from client import CampusTradeClient

from fixtures import (
    connect_database,
    create_test_accounts,
)

from test_reservation import (
    check,
    wait_until,
    query_database,
    get_active_queue,
    get_draws,
    cleanup,
)


def get_round(connection, round_id):
    rows = query_database(
        connection,
        """
        SELECT *
        FROM reservation_rounds
        WHERE id = %s
        """,
        (round_id,)
    )

    return rows[0]


def get_queue(connection, round_id):
    return query_database(
        connection,
        """
        SELECT *
        FROM product_reservations
        WHERE round_id = %s
        ORDER BY queue_position, id
        """,
        (round_id,)
    )


def start_matching(
    client,
    product_id,
    round_id,
    expected_status=200
):
    return client.request(
        "POST",
        f"/api/products/{product_id}/matching",
        params={
            "roundId": round_id
        },
        expected_status=expected_status
    )


def verify_matching(
    connection,
    round_id,
    response,
    expected_queue
):
    round_record = get_round(
        connection,
        round_id
    )

    check(
        round_record["status"] == "MATCHING",
        "Round entered MATCHING"
    )

    check(
        response["roundStatus"] == "MATCHING",
        "API reports MATCHING"
    )

    check(
        response["reservationStatus"] == "INVITED",
        "API reports INVITED"
    )

    queue = get_queue(
        connection,
        round_id
    )

    invited = [
        row for row in queue
        if row["status"] == "INVITED"
    ]

    active = [
        row for row in queue
        if row["status"] == "ACTIVE"
    ]

    check(
        len(invited) == 1,
        "Exactly one invited buyer"
    )

    winner = invited[0]

    check(
        winner["id"] == expected_queue[0]["id"],
        "First candidate received invitation"
    )

    check(
        winner["buyer_id"]
        == response["buyerId"],
        "API buyer ID matches database"
    )

    check(
        winner["id"]
        == response["reservationId"],
        "API reservation ID matches database"
    )

    check(
        winner["queue_position"] == 1,
        "Invited buyer retains first position"
    )

    check(
        [
            (row["id"], row["queue_position"])
            for row in active
        ] == [
            (row["id"], row["queue_position"])
            for row in expected_queue[1:]
        ],
        "Remaining queue order is unchanged"
    )

    check(
        round_record["frozen_at"] is not None,
        "Queue freeze time persisted"
    )

    check(
        round_record["seller_responded_at"]
        == winner["invited_at"],
        "Seller response and invitation times match"
    )

    matching_seconds = (
        round_record["matching_deadline"]
        - round_record["seller_responded_at"]
    ).total_seconds()

    invitation_seconds = (
        winner["invitation_deadline"]
        - winner["invited_at"]
    ).total_seconds()

    check(
        matching_seconds == 60,
        "Matching period uses integration configuration (60s)"
    )

    check(
        invitation_seconds == 20,
        "Buyer response period uses integration configuration (20s)"
    )

    check(
        winner["invitation_deadline"]
        <= round_record["matching_deadline"],
        "Invitation deadline respects matching deadline"
    )

    check(
        datetime.fromisoformat(
            response["matchingDeadline"]
        ) == round_record["matching_deadline"],
        "API matching deadline matches database"
    )

    check(
        datetime.fromisoformat(
            response["invitationDeadline"]
        ) == winner["invitation_deadline"],
        "API invitation deadline matches database"
    )

    return round_record


# ==========================================
# Scenario 1:
# Priority invitation, security and stale round
# ==========================================

def test_priority_matching(
    connection,
    clients,
    product_id
):
    seller = clients["seller"]
    buyer_a = clients["buyer_a"]
    buyer_b = clients["buyer_b"]
    buyer_c = clients["buyer_c"]
    buyer_d = clients["buyer_d"]

    # Create and cancel an old round.
    old = buyer_d.reserve(product_id)

    old_round_id = old["roundId"]

    buyer_d.cancel(
        product_id,
        old["reservationId"]
    )

    check(
        get_round(
            connection,
            old_round_id
        )["status"] == "CANCELLED",
        "Previous round was cancelled"
    )

    # Create a new round.
    a = buyer_a.reserve(product_id)
    b = buyer_b.reserve(product_id)

    round_id = a["roundId"]

    check(
        round_id != old_round_id,
        "A new reservation round was created"
    )

    check(
        b["roundId"] == round_id,
        "Both buyers joined the same round"
    )

    # Non-owner must not start matching.
    start_matching(
        buyer_c,
        product_id,
        round_id,
        expected_status=403
    )

    check(
        get_round(
            connection,
            round_id
        )["status"] == "OPEN",
        "Non-owner cannot start matching"
    )

    # Old round ID must not affect the new round.
    start_matching(
        seller,
        product_id,
        old_round_id,
        expected_status=409
    )

    check(
        get_round(
            connection,
            round_id
        )["status"] == "OPEN",
        "Stale round request cannot start matching"
    )

    original_queue = get_active_queue(
        connection,
        round_id
    )

    check(
        len(original_queue) == 2,
        "Two active buyers before invitation"
    )

    response = start_matching(
        seller,
        product_id,
        round_id
    )

    round_record = verify_matching(
        connection,
        round_id,
        response,
        original_queue
    )

    check(
        round_record["seller_responded_at"]
        < round_record["priority_ends_at"],
        "Seller invited during priority window"
    )

    check(
        response["reservationId"]
        == a["reservationId"],
        "First reserved buyer received invitation"
    )

    check(
        round_record["draw_version"] == 0,
        "No random draw during priority invitation"
    )

    check(
        len(get_draws(connection, round_id)) == 0,
        "No unnecessary draw history created"
    )

    # New buyer cannot join after early freeze.
    buyer_c.reserve(
        product_id,
        expected_status=409
    )

    check(
        len(get_queue(connection, round_id)) == 2,
        "No new reservation after matching starts"
    )

    # Duplicate invitation must not reset deadlines.
    before = get_round(
        connection,
        round_id
    )

    queue_before = get_queue(
        connection,
        round_id
    )

    start_matching(
        seller,
        product_id,
        round_id,
        expected_status=409
    )

    after = get_round(
        connection,
        round_id
    )

    check(
        before == after,
        "Repeated invitation leaves round unchanged"
    )

    check(
        queue_before
        == get_queue(connection, round_id),
        "Repeated invitation leaves queue unchanged"
    )

    # Wait until the original priority period ends.
    # Scheduler must not draw again in MATCHING.
    wait_until(
        lambda: query_database(
            connection,
            "SELECT NOW(3) AS db_now"
        )[0]["db_now"],
        lambda current: (
            current > round_record["priority_ends_at"]
        ),
        timeout=20
    )

    check(
        len(get_draws(connection, round_id)) == 0,
        "Scheduler does not draw matching rounds"
    )


# ==========================================
# Scenario 2:
# Invitation after dynamic random draw
# ==========================================

def test_dynamic_matching(
    connection,
    clients,
    product_id
):
    seller = clients["seller"]
    buyer_a = clients["buyer_a"]
    buyer_b = clients["buyer_b"]
    buyer_c = clients["buyer_c"]

    a = buyer_a.reserve(product_id)
    buyer_b.reserve(product_id)

    round_id = a["roundId"]

    wait_until(
        lambda: get_round(
            connection,
            round_id
        ),
        lambda row: row["draw_version"] >= 1,
        timeout=30
    )

    buyer_c.reserve(product_id)

    round_record = get_round(
        connection,
        round_id
    )

    check(
        round_record["draw_version"] == 2,
        "Dynamic redraw completed"
    )

    original_queue = get_active_queue(
        connection,
        round_id
    )

    original_draws = get_draws(
        connection,
        round_id
    )

    check(
        len(original_queue) == 3,
        "Three candidates after dynamic draw"
    )

    response = start_matching(
        seller,
        product_id,
        round_id
    )

    result = verify_matching(
        connection,
        round_id,
        response,
        original_queue
    )

    check(
        result["draw_version"]
        == round_record["draw_version"],
        "Invitation preserves draw version"
    )

    check(
        original_draws
        == get_draws(connection, round_id),
        "Invitation preserves draw history"
    )

    check(
        result["seller_responded_at"]
        < result["cooling_ends_at"],
        "Matching started before natural freeze"
    )


# ==========================================
# Scenario 3:
# Invitation after natural queue freeze
# ==========================================

def test_frozen_matching(
    connection,
    clients,
    product_id
):
    seller = clients["seller"]
    buyer_a = clients["buyer_a"]
    buyer_b = clients["buyer_b"]

    a = buyer_a.reserve(product_id)
    buyer_b.reserve(product_id)

    round_id = a["roundId"]

    frozen = wait_until(
        lambda: get_round(
            connection,
            round_id
        ),
        lambda row: row["status"] == "FROZEN",
        timeout=80
    )

    check(
        frozen["frozen_at"] is not None,
        "Scheduler froze the reservation round"
    )

    original_queue = get_active_queue(
        connection,
        round_id
    )

    original_draws = get_draws(
        connection,
        round_id
    )

    response = start_matching(
        seller,
        product_id,
        round_id
    )

    result = verify_matching(
        connection,
        round_id,
        response,
        original_queue
    )

    check(
        result["frozen_at"] == frozen["frozen_at"],
        "Original freeze time is preserved"
    )

    check(
        result["draw_version"]
        == frozen["draw_version"],
        "Frozen draw version is preserved"
    )

    check(
        original_draws
        == get_draws(connection, round_id),
        "Frozen draw history is preserved"
    )


# ==========================================
# Independent scenario runner
# ==========================================

def run_scenario(name, test_function):
    print("\n" + "=" * 50)
    print(name)
    print("=" * 50)

    connection = connect_database()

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
            "title": "IT trade matching test",
            "description": name,
            "price": 99.00,
            "category": "OTHER",
            "conditionLevel": "GOOD"
        })

        seller.publish_product(product_id)

        print(
            f"[PASS] Product {product_id} published"
        )

        test_function(
            connection,
            clients,
            product_id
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


def main():
    run_scenario(
        "Scenario 1: Priority matching and security",
        test_priority_matching
    )

    run_scenario(
        "Scenario 2: Dynamic draw matching",
        test_dynamic_matching
    )

    run_scenario(
        "Scenario 3: Frozen queue matching",
        test_frozen_matching
    )

    print("\n" + "=" * 50)
    print("ALL TRADE MATCHING TESTS PASSED")
    print("=" * 50)


if __name__ == "__main__":
    main()
