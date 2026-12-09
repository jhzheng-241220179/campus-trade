from getpass import getpass

from test_reservation import check

from test_trade_response import (
    run_scenario,
    get_product,
)

from test_trade_fulfillment import (
    create_active_trade,
    confirm,
)

from test_trade_negotiation import (
    admin_cancel,
)


def my_trades(
    client,
    status=None,
    page=1,
    size=20,
    expected_status=200,
):
    params = {
        "page": page,
        "size": size,
    }

    if status is not None:
        params["status"] = status

    return client.request(
        "GET",
        "/api/trades/mine",
        params=params,
        expected_status=expected_status,
    )


def trade_detail(
    client,
    trade_id,
    expected_status=200,
):
    return client.request(
        "GET",
        f"/api/trades/{trade_id}",
        expected_status=expected_status,
    )


def admin_trades(
    client,
    status=None,
    expected_status=200,
):
    params = {
        "page": 1,
        "size": 100,
    }

    if status is not None:
        params["status"] = status

    return client.request(
        "GET",
        "/api/admin/trades",
        params=params,
        expected_status=expected_status,
    )


def contains_trade(result, trade_id):
    return any(
        item["tradeId"] == trade_id
        for item in result["items"]
    )


def test_active_history(
    connection,
    clients,
    product_id,
    accounts,
):
    seller = clients["seller"]
    buyer = clients["buyer_a"]
    outsider = clients["buyer_b"]
    admin = clients["admin"]

    trade_id = create_active_trade(
        connection,
        clients,
        product_id,
        accounts,
    )

    seller_result = my_trades(seller)

    buyer_result = my_trades(buyer)

    check(
        seller_result["total"] == 1
        and buyer_result["total"] == 1,
        "H01: Seller and buyer can query trade list",
    )

    check(
        contains_trade(seller_result, trade_id)
        and contains_trade(buyer_result, trade_id),
        "H01: Both participants see correct trade",
    )

    item = seller_result["items"][0]

    check(
        item["productId"] == product_id
        and item["status"] == "IN_PROGRESS"
        and item["productTitle"]
        == get_product(connection, product_id)["title"],
        "H01: SQL JOIN and record mapping are correct",
    )

    check(
        "counterpartyContactValue" not in item,
        "H01: Trade summary contains no contact data",
    )

    check(
        my_trades(outsider)["total"] == 0,
        "H02: Outsider has no access to trade list",
    )

    trade_detail(
        outsider,
        trade_id,
        expected_status=404,
    )

    result = trade_detail(seller, trade_id)

    check(
        result["trade"]["tradeId"] == trade_id
        and result["productTitle"] == item["productTitle"],
        "H02: Participant can query trade by ID",
    )

    for status in ["COMPLETED", "CANCELLED"]:
        result = my_trades(seller, status=status)

        check(
            result["total"] == 0,
            f"H03: {status} filter excludes active trade",
        )

    result = my_trades(
        seller,
        status="IN_PROGRESS",
        size=1,
    )

    check(
        result["total"] == 1
        and result["page"] == 1
        and result["size"] == 1
        and len(result["items"]) == 1,
        "H03: Pagination metadata correct",
    )

    result = my_trades(
        seller,
        page=2,
        size=1,
    )

    check(
        result["total"] == 1
        and result["items"] == [],
        "H03: Page beyond total returns empty list",
    )

    my_trades(
        seller,
        page=0,
        expected_status=400,
    )

    my_trades(
        seller,
        size=101,
        expected_status=400,
    )

    my_trades(
        seller,
        status="INVALID",
        expected_status=400,
    )

    admin_trades(
        seller,
        expected_status=403,
    )

    result = admin_trades(
        admin,
        status="IN_PROGRESS",
    )

    check(
        contains_trade(result, trade_id),
        "H04: Administrator can query active trade",
    )

    confirm(seller, trade_id)
    confirm(buyer, trade_id)

    check(
        my_trades(
            seller,
            status="IN_PROGRESS",
        )["total"] == 0,
        "H05: Completed trade leaves active list",
    )

    result = my_trades(
        buyer,
        status="COMPLETED",
    )

    check(
        contains_trade(result, trade_id),
        "H05: Completed trade appears in history",
    )

    for client in [seller, buyer]:
        detail = trade_detail(
            client,
            trade_id,
        )["trade"]

        check(
            detail["status"] == "COMPLETED"
            and detail["sellerConfirmedAt"] is not None
            and detail["buyerConfirmedAt"] is not None
            and detail["completedAt"] is not None,
            "H05: Completed detail retains fulfillment records",
        )

        check(
            detail["counterpartyContactType"] is None
            and detail["counterpartyContactValue"] is None,
            "H05: Completed history hides contact",
        )


def test_cancelled_history(
    connection,
    clients,
    product_id,
    accounts,
):
    seller = clients["seller"]
    buyer = clients["buyer_a"]
    outsider = clients["buyer_b"]
    admin = clients["admin"]

    trade_id = create_active_trade(
        connection,
        clients,
        product_id,
        accounts,
    )

    confirm(seller, trade_id)

    admin_cancel(
        admin,
        trade_id,
        "Trade history integration test",
    )

    result = my_trades(
        buyer,
        status="CANCELLED",
    )

    check(
        contains_trade(result, trade_id),
        "H06: Cancelled trade appears in history",
    )

    detail = trade_detail(
        buyer,
        trade_id,
    )["trade"]

    check(
        detail["status"] == "CANCELLED"
        and detail["cancellationReason"]
        == "ADMIN_CANCELLED",
        "H06: Cancellation reason retained",
    )

    check(
        detail["sellerConfirmedAt"] is not None
        and detail["buyerConfirmedAt"] is None,
        "H06: Cancellation preserves earlier confirmation",
    )

    check(
        detail["counterpartyContactValue"] is None,
        "H06: Cancelled trade hides contact",
    )

    seller.publish_product(product_id)

    check(
        get_product(
            connection,
            product_id,
        )["status"] == "PUBLISHED",
        "H07: Cancelled product can be republished",
    )

    check(
        trade_detail(
            buyer,
            trade_id,
        )["trade"]["status"] == "CANCELLED",
        "H07: Old history survives republish",
    )

    trade_detail(
        outsider,
        trade_id,
        expected_status=404,
    )

    check(
        my_trades(outsider)["total"] == 0,
        "H07: Old history remains private",
    )

    result = admin_trades(
        admin,
        status="CANCELLED",
    )

    check(
        contains_trade(result, trade_id),
        "H08: Administrator sees cancelled history",
    )


def main():
    password = getpass(
        "Test database app password: "
    )

    run_scenario(
        "H01-H05: Active and completed trade history",
        test_active_history,
        password,
    )

    run_scenario(
        "H06-H08: Cancelled trade history",
        test_cancelled_history,
        password,
    )

    print("\n" + "=" * 60)
    print("ALL 8 TRADE HISTORY TEST GROUPS PASSED")
    print("=" * 60)


if __name__ == "__main__":
    main()