import struct
import zlib
import re

from pathlib import Path
from datetime import datetime
from decimal import Decimal
from getpass import getpass

from client import CampusTradeClient, BASE_URL

from fixtures import (
    connect_database,
    create_test_accounts,
)

from test_reservation import (
    check,
    query_database,
    cleanup,
)

from test_trade_matching import start_matching

from test_trade_response import (
    respond,
    get_matching_queue,
    get_client_by_buyer_id,
    get_trades,
)


# ==================================================
# 测试图片及文件存储目录
# ==================================================

PROJECT_ROOT = Path(__file__).resolve().parents[2]

IMAGE_ROOT = (
    PROJECT_ROOT
    / "backend"
    / "uploads"
    / "products"
)


def create_test_png():

    def chunk(name, data):

        content = name + data

        return (
            struct.pack(">I", len(data))
            + content
            + struct.pack(
                ">I",
                zlib.crc32(content) & 0xffffffff
            )
        )

    width = 32
    height = 32

    header = struct.pack(
        ">IIBBBBB",
        width,
        height,
        8,
        2,
        0,
        0,
        0
    )

    # 每行以PNG过滤器字节0开头。
    row = b"\x00" + bytes([65, 105, 225]) * width

    pixels = row * height

    return (
        b"\x89PNG\r\n\x1a\n"
        + chunk(b"IHDR", header)
        + chunk(b"IDAT", zlib.compress(pixels))
        + chunk(b"IEND", b"")
    )


def upload_test_image(seller, product_id):

    if seller.csrf_token is None:
        seller.refresh_csrf()

    image_bytes = create_test_png()

    response = seller.session.post(
        f"{BASE_URL}/api/products/{product_id}/images",
        headers={
            seller.csrf_header: seller.csrf_token
        },
        files={
            "file": (
                "day29-test.png",
                image_bytes,
                "image/png"
            )
        },
        timeout=10,
        allow_redirects=False
    )

    check(
        response.status_code == 200,
        f"Upload image: HTTP {response.status_code}"
    )

    payload = response.json()

    check(
        payload["code"] == 200,
        "Image upload succeeded"
    )

    return payload["data"], image_bytes


# ==================================================
# HTTP查询辅助方法
# ==================================================

def get_my_trade(
    client,
    product_id,
    expected_status=200
):

    return client.request(
        "GET",
        f"/api/products/{product_id}/trade/mine",
        expected_status=expected_status
    )


def get_trading_product(
    client,
    product_id,
    expected_status=200
):

    return client.request(
        "GET",
        f"/api/products/{product_id}/trade/product",
        expected_status=expected_status
    )


def get_public_product(
    client,
    product_id,
    expected_status=200
):

    return client.request(
        "GET",
        f"/api/products/{product_id}",
        expected_status=expected_status
    )


def get_images(
    client,
    product_id,
    expected_status=200
):

    return client.request(
        "GET",
        f"/api/products/{product_id}/images",
        expected_status=expected_status
    )


def read_image(
    client,
    product_id,
    image_id,
    expected_status=200
):

    response = client.session.get(
        (
            f"{BASE_URL}/api/products/"
            f"{product_id}/images/{image_id}"
        ),
        timeout=10,
        allow_redirects=False
    )

    check(
        response.status_code == expected_status,
        (
            f"{client.name} image access: "
            f"HTTP {expected_status}"
        )
    )

    return response


def parse_time(value):

    return datetime.fromisoformat(value)


# ==================================================
# Q01：普通预约阶段
# ==================================================

def test_open_round(
    clients,
    product_id
):

    seller = clients["seller"]
    buyer_a = clients["buyer_a"]
    buyer_b = clients["buyer_b"]

    initial = seller.get_reservation(
        product_id
    )

    check(
        initial["canStartMatching"] is False,
        "Q01: Seller cannot start empty matching"
    )

    check(
        initial["canRespond"] is False,
        "Q01: Seller cannot respond to invitation"
    )

    check(
        initial["matchingDeadline"] is None,
        "Q01: No matching deadline before reservation"
    )

    first = buyer_a.reserve(product_id)

    second = buyer_b.reserve(product_id)

    round_id = first["roundId"]

    check(
        second["roundId"] == round_id,
        "Q01: Both buyers joined same round"
    )

    seller_state = seller.get_reservation(
        product_id
    )

    check(
        seller_state["canStartMatching"] is True,
        "Q01: Seller can start matching"
    )

    check(
        seller_state["activeReservationCount"] == 2,
        "Q01: Seller sees two candidates"
    )

    for buyer in [buyer_a, buyer_b]:

        state = buyer.get_reservation(product_id)

        check(
            state["canStartMatching"] is False,
            "Q01: Buyer cannot start matching"
        )

        check(
            state["canRespond"] is False,
            "Q01: Buyer cannot respond before matching"
        )

        check(
            state["invitationDeadline"] is None,
            "Q01: No invitation deadline before matching"
        )

    return round_id


# ==================================================
# Q02-Q04：匹配查询及信息隔离
# ==================================================

def test_matching_query(
    connection,
    clients,
    accounts,
    product_id,
    round_id
):

    seller = clients["seller"]

    response = start_matching(
        seller,
        product_id,
        round_id
    )

    queue = get_matching_queue(
        connection,
        round_id
    )

    check(
        len(queue) == 2,
        "Q02: Matching contains two candidates"
    )

    first = queue[0]
    second = queue[1]

    invited = get_client_by_buyer_id(
        clients,
        accounts,
        first["buyer_id"]
    )

    waiting = get_client_by_buyer_id(
        clients,
        accounts,
        second["buyer_id"]
    )

    seller_state = seller.get_reservation(
        product_id
    )

    check(
        seller_state["roundStatus"] == "MATCHING",
        "Q02: Seller sees MATCHING"
    )

    check(
        seller_state["matchingDeadline"]
        == response["matchingDeadline"],
        "Q02: Matching deadline is consistent"
    )

    check(
        seller_state["canStartMatching"] is False,
        "Q02: Seller cannot restart matching"
    )

    check(
        seller_state["canRespond"] is False,
        "Q02: Seller cannot respond"
    )

    check(
        seller_state["reservationId"] is None
        and seller_state["invitedAt"] is None
        and seller_state["invitationDeadline"] is None,
        "Q02: Seller query does not expose invitation"
    )

    invited_state = invited.get_reservation(
        product_id
    )

    check(
        invited_state["reservationStatus"]
        == "INVITED",
        "Q03: First buyer sees invitation"
    )

    check(
        invited_state["queuePosition"] == 1,
        "Q03: Invited buyer has first position"
    )

    check(
        invited_state["canRespond"] is True,
        "Q03: Invited buyer can respond"
    )

    check(
        invited_state["canReserve"] is False
        and invited_state["canCancel"] is False,
        "Q03: Regular reservation operations disabled"
    )

    check(
        invited_state["invitedAt"] is not None
        and invited_state["invitationDeadline"] is not None,
        "Q03: Invitation timestamps are present"
    )

    check(
        parse_time(invited_state["invitationDeadline"])
        <= parse_time(invited_state["matchingDeadline"]),
        "Q03: Invitation deadline is capped"
    )

    check(
        parse_time(invited_state["invitedAt"])
        < parse_time(invited_state["invitationDeadline"]),
        "Q03: Invitation time interval is valid"
    )

    waiting_state = waiting.get_reservation(
        product_id
    )

    check(
        waiting_state["reservationStatus"] == "ACTIVE",
        "Q04: Waiting buyer remains ACTIVE"
    )

    check(
        waiting_state["queuePosition"] == 2,
        "Q04: Waiting buyer has second position"
    )

    check(
        waiting_state["canRespond"] is False,
        "Q04: Waiting buyer cannot respond"
    )

    check(
        waiting_state["invitedAt"] is None
        and waiting_state["invitationDeadline"] is None,
        "Q04: Waiting buyer cannot see invitation time"
    )

    check(
        waiting_state["matchingDeadline"]
        == invited_state["matchingDeadline"],
        "Q04: Candidates share matching deadline"
    )

    return invited, waiting, first, second


# ==================================================
# Q05：拒绝后的候补递补
# ==================================================

def test_decline_query(
    invited,
    waiting,
    first,
    second,
    product_id,
    round_id
):

    before = waiting.get_reservation(
        product_id
    )

    response = respond(
        invited,
        product_id,
        round_id,
        first["id"],
        "decline"
    )

    check(
        response["reservationStatus"] == "DECLINED",
        "Q05: First buyer declined invitation"
    )

    declined_state = invited.get_reservation(
        product_id
    )

    check(
        declined_state["canRespond"] is False,
        "Q05: Declined buyer cannot respond again"
    )

    promoted = waiting.get_reservation(
        product_id
    )

    check(
        promoted["reservationId"] == second["id"],
        "Q05: Correct candidate promoted"
    )

    check(
        promoted["reservationStatus"] == "INVITED",
        "Q05: Second buyer received invitation"
    )

    check(
        promoted["queuePosition"] == 1,
        "Q05: Second buyer moved to first position"
    )

    check(
        promoted["canRespond"] is True,
        "Q05: Promoted buyer can respond"
    )

    check(
        promoted["matchingDeadline"]
        == before["matchingDeadline"],
        "Q05: Matching deadline remains unchanged"
    )

    check(
        promoted["drawVersion"] == before["drawVersion"],
        "Q05: Promotion does not redraw"
    )


# ==================================================
# Q06：正式交易查询
# ==================================================

def test_trade_details(
    connection,
    clients,
    accounts,
    waiting,
    second,
    product_id,
    round_id
):

    response = respond(
        waiting,
        product_id,
        round_id,
        second["id"],
        "accept"
    )

    trade_id = response["tradeId"]

    check(
        trade_id is not None,
        "Q06: Acceptance created formal trade"
    )

    seller_trade = get_my_trade(
        clients["seller"],
        product_id
    )

    buyer_trade = get_my_trade(
        waiting,
        product_id
    )

    trades = get_trades(
        connection,
        round_id
    )

    check(
        len(trades) == 1,
        "Q06: Exactly one trade exists"
    )

    for detail in [seller_trade, buyer_trade]:

        check(
            detail is not None,
            "Q06: Participant can query trade"
        )

        check(
            detail["tradeId"] == trade_id,
            "Q06: Trade ID is correct"
        )

        check(
            detail["productId"] == product_id
            and detail["roundId"] == round_id,
            "Q06: Product and round IDs are correct"
        )

        check(
            detail["buyerId"] == second["buyer_id"]
            and detail["sellerId"] == accounts["seller"].id,
            "Q06: Trade participants are correct"
        )

        check(
            detail["status"] == "IN_PROGRESS",
            "Q06: Trade status is IN_PROGRESS"
        )

        check(
            Decimal(str(detail["price"]))
            == Decimal("99.00"),
            "Q06: Price snapshot is correct"
        )

        deadline = parse_time(
            detail["fulfillmentDeadline"]
        )

        created = parse_time(
            detail["createdAt"]
        )

        check(
            deadline == parse_time(
                response["fulfillmentDeadline"]
            ),
            "Q06: Fulfillment deadline matches acceptance"
        )

        check(
            (deadline - created).total_seconds()
            == 72 * 3600,
            "Q06: Fulfillment period is 72 hours"
        )

        check(
            detail["serverTime"] is not None,
            "Q06: Server time is available"
        )

    # 两次查询的serverTime可以不同，
    # 但正式交易数据必须一致。
    seller_data = {
        key: value
        for key, value in seller_trade.items()
        if key != "serverTime"
    }

    buyer_data = {
        key: value
        for key, value in buyer_trade.items()
        if key != "serverTime"
    }

    check(
        seller_data == buyer_data,
        "Q06: Both participants see same trade data"
    )


# ==================================================
# Q07-Q08：正式交易与商品详情访问权限
# ==================================================

def test_product_access(
    clients,
    invited,
    waiting,
    anonymous,
    product_id
):

    seller = clients["seller"]

    outsider = clients["buyer_c"]

    participants = [
        seller,
        waiting
    ]

    non_participants = [
        invited,
        outsider
    ]

    for client in non_participants:

        check(
            get_my_trade(client, product_id) is None,
            f"Q07: {client.name} cannot query trade"
        )

        get_trading_product(
            client,
            product_id,
            expected_status=404
        )

        print(
            f"[PASS] Q08: {client.name} denied private product"
        )

    for client in participants:

        product = get_trading_product(
            client,
            product_id
        )

        check(
            product["id"] == product_id,
            "Q08: Participant receives correct product"
        )

        check(
            product["status"] == "TRADING",
            "Q08: Product status is TRADING"
        )

    # 即使是交易参与者，也不能再通过公开接口
    # 获取已进入TRADING的商品。
    for client in [
        seller,
        waiting,
        invited,
        outsider,
        anonymous
    ]:

        get_public_product(
            client,
            product_id,
            expected_status=404
        )

        print(
            f"[PASS] Q08: Public endpoint hides "
            f"trading product from {client.name}"
        )


# ==================================================
# Q09-Q11：图片访问及匿名用户
# ==================================================

def test_image_access(
    clients,
    invited,
    waiting,
    anonymous,
    product_id,
    image,
    image_bytes
):

    image_id = image["id"]

    participants = [
        clients["seller"],
        waiting
    ]

    non_participants = [
        invited,
        clients["buyer_c"],
        anonymous
    ]

    for client in participants:

        images = get_images(
            client,
            product_id
        )

        check(
            len(images) == 1,
            f"Q09: {client.name} can list image"
        )

        check(
            images[0]["id"] == image_id,
            "Q09: Correct image returned"
        )

        response = read_image(
            client,
            product_id,
            image_id
        )

        check(
            response.content == image_bytes,
            "Q10: Actual image bytes are correct"
        )

        check(
            response.headers.get(
                "Content-Type", ""
            ).startswith("image/png"),
            "Q10: PNG content type is correct"
        )

    for client in non_participants:

        get_images(
            client,
            product_id,
            expected_status=404
        )

        print(
            f"[PASS] Q09: {client.name} denied image list"
        )

        read_image(
            client,
            product_id,
            image_id,
            expected_status=404
        )

    get_my_trade(
        anonymous,
        product_id,
        expected_status=401
    )

    print(
        "[PASS] Q11: Anonymous trade query denied"
    )

    get_trading_product(
        anonymous,
        product_id,
        expected_status=401
    )

    print(
        "[PASS] Q11: Anonymous private product query denied"
    )


# ==================================================
# 精确清理本次上传的测试图片
# ==================================================

def get_test_image_path(
    connection,
    product_id,
    image_id
):

    rows = query_database(
        connection,
        """
        SELECT storage_name
        FROM product_images
        WHERE product_id = %s
          AND id = %s
        """,
        (
            product_id,
            image_id
        )
    )

    check(
        len(rows) == 1,
        "Test image database record located"
    )

    storage_name = rows[0]["storage_name"]

    # 文件名必须符合后端UUID命名规则，
    # 不允许任意路径或目录跳转。
    if not re.fullmatch(
        r"[0-9a-fA-F-]{36}\.png",
        storage_name
    ):

        raise RuntimeError(
            "Unexpected test image storage name"
        )

    root = IMAGE_ROOT.resolve()

    path = (
        root
        / str(product_id)
        / storage_name
    ).resolve()

    if not path.is_relative_to(root):

        raise RuntimeError(
            "Unsafe image cleanup path"
        )

    if not path.is_file():

        raise RuntimeError(
            f"Test image file not found: {path}"
        )

    return path


def cleanup_image(image_path):

    if image_path is None:
        return

    image_path.unlink(
        missing_ok=True
    )

    # 仅当目录为空时删除目录。
    try:

        image_path.parent.rmdir()

    except OSError:

        pass

    print(
        "[PASS] Test image file cleaned up"
    )


# ==================================================
# 主程序
# ==================================================

def main():

    password = getpass(
        "Test database app password: "
    )

    connection = connect_database(password)

    accounts = {}
    clients = {}

    anonymous = CampusTradeClient("Anonymous")

    product_id = None
    image_path = None

    passed = False

    try:

        accounts = create_test_accounts(
            connection
        )

        # 实际只使用四个登录账号。
        for key in [
            "seller",
            "buyer_a",
            "buyer_b",
            "buyer_c"
        ]:

            account = accounts[key]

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
            "title": "IT Day29 trade query",
            "description": "Trade query and image access test",
            "price": 99.00,
            "category": "OTHER",
            "conditionLevel": "GOOD"
        })

        print(
            f"[INFO] Test product: {product_id}"
        )

        # 图片必须在DRAFT阶段上传。
        image, image_bytes = upload_test_image(
            seller,
            product_id
        )

        image_path = get_test_image_path(
            connection,
            product_id,
            image["id"]
        )

        seller.publish_product(
            product_id
        )

        print("[PASS] Test product published")

        # 建立交易前不存在正式交易。
        check(
            get_my_trade(
                seller,
                product_id
            ) is None,
            "No active trade before matching"
        )

        # 在售商品图片仍允许匿名读取。
        public_image = read_image(
            anonymous,
            product_id,
            image["id"]
        )

        check(
            public_image.content == image_bytes,
            "Published product image remains public"
        )

        round_id = test_open_round(
            clients,
            product_id
        )

        (
            invited,
            waiting,
            first,
            second
        ) = test_matching_query(
            connection,
            clients,
            accounts,
            product_id,
            round_id
        )

        test_decline_query(
            invited,
            waiting,
            first,
            second,
            product_id,
            round_id
        )

        test_trade_details(
            connection,
            clients,
            accounts,
            waiting,
            second,
            product_id,
            round_id
        )

        test_product_access(
            clients,
            invited,
            waiting,
            anonymous,
            product_id
        )

        test_image_access(
            clients,
            invited,
            waiting,
            anonymous,
            product_id,
            image,
            image_bytes
        )

        passed = True

    finally:

        for client in clients.values():

            try:

                client.logout()

            except Exception:

                pass

            finally:

                client.close()

        anonymous.close()

        try:

            if passed:

                cleanup(
                    connection,
                    accounts,
                    product_id
                )

                cleanup_image(image_path)

            else:

                connection.rollback()

                print(
                    "[INFO] Failed test data retained"
                )

                print(
                    "[INFO] Product ID:",
                    product_id
                )

                print(
                    "[INFO] Image path:",
                    image_path
                )

        finally:

            connection.close()

    print("\n" + "=" * 60)

    print(
        "ALL 11 TRADE QUERY TEST GROUPS PASSED"
    )

    print("=" * 60)


if __name__ == "__main__":
    main()