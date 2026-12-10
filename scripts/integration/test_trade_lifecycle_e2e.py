from datetime import timedelta
from getpass import getpass
from pathlib import Path
from urllib.parse import urlencode

from playwright.sync_api import (
    sync_playwright,
    expect,
)

from test_trade_e2e import (
    FRONTEND_URL,
    create_page,
    click_button,
    expect_heading,
)

from test_reservation import (
    check,
    query_database,
    wait_until,
)

from test_trade_response import (
    run_scenario,
    get_product,
    prepare_matching,
    respond,
)

from test_trade_fulfillment import (
    create_active_trade,
    execute_update,
)


TIMEOUT = 30000

ARTIFACT_DIR = (
    Path(__file__).resolve().parent
    / "artifacts"
    / "day32"
)


# ==================================================
# 公共辅助方法
# ==================================================

def open_page(page, path):

    page.goto(
        f"{FRONTEND_URL}{path}"
    )


def login(page, account, redirect="/"):

    query = urlencode({
        "redirect": redirect
    })

    open_page(
        page,
        f"/login?{query}"
    )

    page.locator(
        "#login-email"
    ).fill(account.email)

    page.locator(
        "#login-password"
    ).fill(account.password)

    click_button(page, "登录")

    expect(page).to_have_url(
        FRONTEND_URL + redirect,
        timeout=TIMEOUT,
    )


def get_trade(connection, trade_id):

    rows = query_database(
        connection,
        """
        SELECT *
        FROM trades
        WHERE id = %s
        """,
        (trade_id,),
    )

    check(
        len(rows) == 1,
        f"Trade {trade_id} exists",
    )

    return rows[0]


def open_trade(page, trade_id):

    open_page(
        page,
        f"/trades/{trade_id}"
    )

    expect_heading(
        page,
        "正式交易",
        timeout=TIMEOUT,
    )


def trade_panel(page):

    return page.locator(
        ".trade-panel"
    )


def expect_trade_status(page, status):

    expect(
        trade_panel(page).locator(
            ".heading .status"
        )
    ).to_have_text(
        status,
        timeout=TIMEOUT,
    )


def expect_no_contact(page):

    expect(
        trade_panel(page).locator(
            ".contact-box"
        )
    ).to_have_count(
        0,
        timeout=TIMEOUT,
    )


def expect_no_operations(page):

    expect(
        trade_panel(page).get_by_role(
            "button",
            name="确认履约",
            exact=True,
        )
    ).to_have_count(0)

    expect(
        page.locator(
            ".negotiation-panel"
        )
    ).to_have_count(0)


def wait_for_trade_status(
    connection,
    trade_id,
    status,
):

    return wait_until(
        lambda: get_trade(
            connection,
            trade_id,
        ),
        lambda row:
            row["status"] == status,
        timeout=30,
    )


def verify_cancelled(
    connection,
    product_id,
    trade_id,
    reason,
):

    trade = wait_for_trade_status(
        connection,
        trade_id,
        "CANCELLED",
    )

    check(
        trade["cancellation_reason"]
        == reason,
        f"Cancellation reason is {reason}",
    )

    check(
        get_product(
            connection,
            product_id,
        )["status"] == "OFF_SHELF",
        "Cancelled product is OFF_SHELF",
    )

    check(
        trade["pending_request_type"]
        is None
        and trade["pending_request_version"]
        is None,
        "Pending negotiation cleared",
    )

    return trade


def set_contact(page, kind, value):

    open_page(page, "/profile")

    expect_heading(
        page,
        "交易联系方式",
    )

    page.locator(
        "#contact-type"
    ).select_option(kind)

    page.locator(
        "#contact-value"
    ).fill(value)

    click_button(
        page,
        "保存联系方式",
    )

    expect(
        page.get_by_text(
            "联系方式已保存",
            exact=True,
        )
    ).to_be_visible(
        timeout=TIMEOUT,
    )


def trade_card(page, trade_id):

    return page.locator(
        ".trade-card"
    ).filter(
        has_text=f"交易 #{trade_id}",
    )


def browser_scenario(
    browser,
    test_function,
):

    def wrapped(
        connection,
        clients,
        product_id,
        accounts,
    ):

        contexts = []
        pages = {}

        try:

            for key in [
                "seller",
                "buyer_a",
                "buyer_b",
                "admin",
            ]:

                context, page = create_page(
                    browser
                )

                contexts.append(context)

                pages[key] = page

                redirect = (
                    "/admin"
                    if key == "admin"
                    else "/profile"
                )

                login(
                    page,
                    accounts[key],
                    redirect,
                )

            test_function(
                connection,
                clients,
                product_id,
                accounts,
                pages,
            )

        except Exception:

            ARTIFACT_DIR.mkdir(
                parents=True,
                exist_ok=True,
            )

            for key, page in pages.items():

                try:

                    page.screenshot(
                        path=str(
                            ARTIFACT_DIR
                            / (
                                f"{test_function.__name__}"
                                f"-{product_id}-{key}.png"
                            )
                        ),
                        full_page=True,
                    )

                except Exception:
                    pass

            print(
                "[INFO] Failure screenshots:",
                ARTIFACT_DIR,
            )

            raise

        finally:

            for context in contexts:
                context.close()

    return wrapped


# ==================================================
# E01-E03 / E10
# 联系方式、交易列表、正常履约与权限
# ==================================================

def test_normal_fulfillment(
    connection,
    clients,
    product_id,
    accounts,
    pages,
):

    seller = pages["seller"]
    buyer = pages["buyer_a"]
    outsider = pages["buyer_b"]

    # E01: 联系方式创建与修改

    set_contact(
        seller,
        "QQ",
        "123456789",
    )

    seller.reload()

    expect(
        seller.locator(
            "#contact-value"
        )
    ).to_have_value(
        "123456789",
        timeout=TIMEOUT,
    )

    set_contact(
        seller,
        "WECHAT",
        "campus_seller",
    )

    set_contact(
        buyer,
        "EMAIL",
        "buyer@example.com",
    )

    print(
        "[PASS] E01: Contact creation and update"
    )

    trade_id = create_active_trade(
        connection,
        clients,
        product_id,
        accounts,
    )

    # E02: 我的交易

    open_page(
        seller,
        "/trades/mine",
    )

    expect_heading(
        seller,
        "我的交易",
    )

    click_button(
        seller,
        "进行中",
    )

    card = trade_card(
        seller,
        trade_id,
    )

    expect(card).to_be_visible(
        timeout=TIMEOUT,
    )

    expect(card).to_contain_text(
        "我是卖家"
    )

    expect(card).to_contain_text(
        "99.00"
    )

    click_button(
        seller,
        "已完成",
    )

    expect_heading(
        seller,
        "暂无已完成的交易",
    )

    click_button(
        seller,
        "进行中",
    )

    trade_card(
        seller,
        trade_id,
    ).get_by_role(
        "link",
        name="查看履约详情",
    ).click()

    expect(seller).to_have_url(
        f"{FRONTEND_URL}/trades/{trade_id}",
        timeout=TIMEOUT,
    )

    expect_trade_status(
        seller,
        "履约中",
    )

    expect(
        seller.locator(".contact-box")
    ).to_contain_text(
        "buyer@example.com",
        timeout=TIMEOUT,
    )

    open_trade(
        buyer,
        trade_id,
    )

    expect(
        buyer.locator(".contact-box")
    ).to_contain_text(
        "campus_seller",
        timeout=TIMEOUT,
    )

    # E10: 第三方用户不能访问交易

    open_page(
        outsider,
        "/trades/mine",
    )

    expect_heading(
        outsider,
        "你还没有正式交易记录",
    )

    open_page(
        outsider,
        f"/trades/{trade_id}",
    )

    expect_heading(
        outsider,
        "无法加载交易",
    )

    expect(
        outsider.locator(".trade-panel")
    ).to_have_count(0)

    # E01: 交易期间实时清除联系方式

    open_page(
        seller,
        "/profile",
    )

    click_button(
        seller,
        "清除联系方式",
    )

    expect(
        seller.get_by_text(
            "联系方式已清除",
            exact=True,
        )
    ).to_be_visible(
        timeout=TIMEOUT,
    )

    expect(
        buyer.get_by_text(
            "对方暂未设置可用的联系方式。",
            exact=True,
        )
    ).to_be_visible(
        timeout=TIMEOUT,
    )

    set_contact(
        seller,
        "QQ",
        "987654321",
    )

    expect(
        buyer.locator(".contact-box")
    ).to_contain_text(
        "987654321",
        timeout=TIMEOUT,
    )

    open_trade(
        seller,
        trade_id,
    )

    print(
        "[PASS] E01: Live contact update and removal"
    )

    print(
        "[PASS] E02: Trade list and status filter"
    )

    # E03: 正常履约

    click_button(
        seller,
        "确认履约",
    )

    expect(
        seller.locator(
            ".confirmation-row"
        ).nth(0)
    ).to_contain_text(
        "已确认",
        timeout=TIMEOUT,
    )

    expect(
        seller.get_by_role(
            "button",
            name="确认履约",
            exact=True,
        )
    ).to_have_count(0)

    expect(
        buyer.locator(
            ".confirmation-row"
        ).nth(0)
    ).to_contain_text(
        "已确认",
        timeout=TIMEOUT,
    )

    click_button(
        buyer,
        "确认履约",
    )

    for page in [seller, buyer]:

        expect_trade_status(
            page,
            "已完成",
        )

        expect_no_contact(page)

        expect_no_operations(page)

    trade = get_trade(
        connection,
        trade_id,
    )

    check(
        trade["status"] == "COMPLETED",
        "Trade completed in database",
    )

    check(
        trade["seller_confirmed_at"]
        is not None
        and trade["buyer_confirmed_at"]
        is not None,
        "Both confirmations persisted",
    )

    check(
        get_product(
            connection,
            product_id,
        )["status"] == "SOLD",
        "Product becomes SOLD",
    )

    open_page(
        seller,
        "/trades/mine",
    )

    click_button(
        seller,
        "已完成",
    )

    expect(
        trade_card(seller, trade_id)
    ).to_contain_text(
        "已完成",
        timeout=TIMEOUT,
    )

    trade_card(
        seller,
        trade_id,
    ).get_by_role(
        "link",
        name="查看交易记录",
    ).click()

    expect_trade_status(
        seller,
        "已完成",
    )

    expect_no_contact(seller)

    expect_no_operations(seller)

    print(
        "[PASS] E03: Normal fulfillment completed"
    )

    print(
        "[PASS] E10: Outsider denied and history private"
    )


# ==================================================
# E04: 协商延期
# ==================================================

def test_extension(
    connection,
    clients,
    product_id,
    accounts,
    pages,
):

    seller = pages["seller"]
    buyer = pages["buyer_a"]

    trade_id = create_active_trade(
        connection,
        clients,
        product_id,
        accounts,
    )

    original = get_trade(
        connection,
        trade_id,
    )

    open_trade(seller, trade_id)
    open_trade(buyer, trade_id)

    # 申请后由对方拒绝。

    click_button(
        seller,
        "申请延期48小时",
    )

    expect(
        seller.get_by_role(
            "button",
            name="撤回延期申请",
            exact=True,
        )
    ).to_be_visible(
        timeout=TIMEOUT,
    )

    expect(
        seller.get_by_role(
            "button",
            name="申请取消交易",
            exact=True,
        )
    ).to_have_count(0)

    click_button(
        buyer,
        "拒绝延期",
    )

    expect(
        seller.get_by_role(
            "button",
            name="申请延期48小时",
            exact=True,
        )
    ).to_be_visible(
        timeout=TIMEOUT,
    )

    check(
        get_trade(
            connection,
            trade_id,
        )["fulfillment_deadline"]
        == original["fulfillment_deadline"],
        "Rejected extension keeps deadline",
    )

    # 申请后主动撤回。

    click_button(
        buyer,
        "申请延期48小时",
    )

    click_button(
        buyer,
        "撤回延期申请",
    )

    expect(
        buyer.get_by_role(
            "button",
            name="申请延期48小时",
            exact=True,
        )
    ).to_be_visible(
        timeout=TIMEOUT,
    )

    # 再次申请，由对方同意。

    click_button(
        seller,
        "申请延期48小时",
    )

    click_button(
        buyer,
        "同意延期",
    )

    for page in [seller, buyer]:

        expect(
            page.locator(
                ".extension-record"
            )
        ).to_be_visible(
            timeout=TIMEOUT,
        )

        expect(
            page.get_by_role(
                "button",
                name="申请延期48小时",
                exact=True,
            )
        ).to_have_count(0)

    extended = get_trade(
        connection,
        trade_id,
    )

    check(
        extended["extended_at"]
        is not None,
        "Extension timestamp saved",
    )

    check(
        extended["fulfillment_deadline"]
        == original["fulfillment_deadline"]
        + timedelta(hours=48),
        "Deadline extended exactly 48 hours",
    )

    check(
        extended["pending_request_type"]
        is None,
        "Extension request cleared",
    )

    print(
        "[PASS] E04: Extension request, reject, "
        "withdraw and accept"
    )


# ==================================================
# E05-E06: 协商取消与重新上架
# ==================================================

def test_cancellation_and_republish(
    connection,
    clients,
    product_id,
    accounts,
    pages,
):

    seller = pages["seller"]
    buyer = pages["buyer_a"]

    trade_id = create_active_trade(
        connection,
        clients,
        product_id,
        accounts,
    )

    open_trade(seller, trade_id)
    open_trade(buyer, trade_id)

    click_button(
        seller,
        "确认履约",
    )

    expect(
        seller.locator(
            ".confirmation-row"
        ).nth(0)
    ).to_contain_text(
        "已确认",
        timeout=TIMEOUT,
    )

    before = get_trade(
        connection,
        trade_id,
    )

    click_button(
        buyer,
        "申请取消交易",
    )

    click_button(
        seller,
        "拒绝取消",
    )

    expect(
        buyer.get_by_role(
            "button",
            name="申请取消交易",
            exact=True,
        )
    ).to_be_visible(
        timeout=TIMEOUT,
    )

    click_button(
        buyer,
        "申请取消交易",
    )

    click_button(
        buyer,
        "撤回取消申请",
    )

    expect(
        buyer.get_by_role(
            "button",
            name="申请取消交易",
            exact=True,
        )
    ).to_be_visible(
        timeout=TIMEOUT,
    )

    click_button(
        seller,
        "申请取消交易",
    )

    click_button(
        buyer,
        "同意取消",
    )

    for page in [seller, buyer]:

        expect_trade_status(
            page,
            "已取消",
        )

        expect_no_contact(page)

        expect_no_operations(page)

    cancelled = verify_cancelled(
        connection,
        product_id,
        trade_id,
        "MUTUAL_AGREEMENT",
    )

    check(
        cancelled["seller_confirmed_at"]
        == before["seller_confirmed_at"],
        "Cancellation preserves confirmation",
    )

    print(
        "[PASS] E05: Mutual cancellation"
    )

    # E06: 浏览器重新上架。

    open_page(
        seller,
        "/products/mine",
    )

    click_button(
        seller,
        "重新上架",
    )

    wait_until(
        lambda: get_product(
            connection,
            product_id,
        ),
        lambda row:
            row["status"] == "PUBLISHED",
        timeout=30,
    )

    check(
        get_trade(
            connection,
            trade_id,
        )["status"] == "CANCELLED",
        "Old trade remains cancelled",
    )

    new_round_id, queue = prepare_matching(
        connection,
        clients,
        product_id,
        buyer_count=1,
    )

    check(
        new_round_id != cancelled["round_id"],
        "Republished product has new round",
    )

    respond(
        clients["buyer_a"],
        product_id,
        new_round_id,
        queue[0]["id"],
        "accept",
    )

    rows = query_database(
        connection,
        """
        SELECT id
        FROM trades
        WHERE product_id = %s
          AND status = 'IN_PROGRESS'
        """,
        (product_id,),
    )

    check(
        len(rows) == 1,
        "Republished product has new active trade",
    )

    new_trade_id = rows[0]["id"]

    check(
        new_trade_id != trade_id,
        "New trade has distinct ID",
    )

    open_trade(
        seller,
        trade_id,
    )

    expect_trade_status(
        seller,
        "已取消",
    )

    expect_no_contact(seller)

    open_trade(
        seller,
        new_trade_id,
    )

    expect_trade_status(
        seller,
        "履约中",
    )

    print(
        "[PASS] E06: Republish and new trade"
    )


# ==================================================
# E07: 超时自动取消
# ==================================================

def test_timeout(
    connection,
    clients,
    product_id,
    accounts,
    pages,
):

    seller = pages["seller"]
    buyer = pages["buyer_a"]

    trade_id = create_active_trade(
        connection,
        clients,
        product_id,
        accounts,
    )

    open_trade(seller, trade_id)
    open_trade(buyer, trade_id)

    click_button(
        seller,
        "确认履约",
    )

    expect(
        seller.locator(
            ".confirmation-row"
        ).nth(0)
    ).to_contain_text(
        "已确认",
        timeout=TIMEOUT,
    )

    execute_update(
        connection,
        """
        UPDATE trades

        SET created_at =
            DATE_SUB(
                created_at,
                INTERVAL 73 HOUR
            ),

            fulfillment_deadline =
            DATE_SUB(
                fulfillment_deadline,
                INTERVAL 73 HOUR
            ),

            seller_confirmed_at =
            DATE_SUB(
                seller_confirmed_at,
                INTERVAL 73 HOUR
            )

        WHERE id = %s
          AND product_id = %s
          AND status = 'IN_PROGRESS'
        """,
        (trade_id, product_id),
    )

    # 不刷新浏览器，等待现有轮询更新页面。

    for page in [seller, buyer]:

        expect_trade_status(
            page,
            "已取消",
        )

        expect(
            trade_panel(page)
        ).to_contain_text(
            "履约超时"
        )

        expect_no_contact(page)

        expect_no_operations(page)

    verify_cancelled(
        connection,
        product_id,
        trade_id,
        "TIMEOUT",
    )

    print(
        "[PASS] E07: Automatic timeout "
        "and UI synchronization"
    )


# ==================================================
# E08: 管理员主动取消
# ==================================================

def test_admin_cancellation(
    connection,
    clients,
    product_id,
    accounts,
    pages,
):

    seller = pages["seller"]
    buyer = pages["buyer_a"]
    admin = pages["admin"]

    trade_id = create_active_trade(
        connection,
        clients,
        product_id,
        accounts,
    )

    open_trade(seller, trade_id)
    open_trade(buyer, trade_id)

    open_page(
        admin,
        "/admin/trades",
    )

    expect_heading(
        admin,
        "正式交易管理",
    )

    click_button(
        admin,
        "进行中",
    )

    card = trade_card(
        admin,
        trade_id,
    )

    expect(card).to_be_visible(
        timeout=TIMEOUT,
    )

    card.get_by_role(
        "button",
        name="管理员取消交易",
        exact=True,
    ).click()

    expect(
        card.get_by_role(
            "button",
            name="确认取消交易",
            exact=True,
        )
    ).to_be_disabled()

    reason = (
        "Day 32 administrator E2E test"
    )

    admin.locator(
        f"#cancel-reason-{trade_id}"
    ).fill(reason)

    card.get_by_role(
        "button",
        name="确认取消交易",
        exact=True,
    ).click()

    expect(
        admin.locator(
            ".success-message"
        )
    ).to_contain_text(
        f"交易 #{trade_id} 已取消",
        timeout=TIMEOUT,
    )

    for page in [seller, buyer]:

        expect_trade_status(
            page,
            "已取消",
        )

        expect(
            trade_panel(page)
        ).to_contain_text(reason)

        expect_no_contact(page)

        expect_no_operations(page)

    cancelled = verify_cancelled(
        connection,
        product_id,
        trade_id,
        "ADMIN_CANCELLED",
    )

    check(
        cancelled["cancellation_detail"]
        == reason,
        "Administrator reason persisted",
    )

    click_button(
        admin,
        "已取消",
    )

    expect(
        trade_card(admin, trade_id)
    ).to_contain_text(
        "管理员主动取消",
        timeout=TIMEOUT,
    )

    print(
        "[PASS] E08: Administrator cancellation"
    )


# ==================================================
# E09: 管理员封禁及强制下架
# ==================================================

def test_admin_governance(
    connection,
    clients,
    product_id,
    accounts,
    pages,
    action,
):

    seller = pages["seller"]
    buyer = pages["buyer_a"]
    admin = pages["admin"]

    buyer_id = accounts["buyer_a"].id

    trade_id = create_active_trade(
        connection,
        clients,
        product_id,
        accounts,
    )

    open_trade(seller, trade_id)
    open_trade(buyer, trade_id)

    open_page(admin, "/admin")

    expect_heading(
        admin,
        "管理后台",
        timeout=TIMEOUT,
    )

    def find_row(record_id):

        return admin.locator(
            "tbody tr"
        ).filter(
            has=admin.get_by_role(
                "cell",
                name=f"#{record_id}",
                exact=True,
            )
        ).filter(
            has=admin.locator(
                f"td:first-child"
            ).get_by_text(
                f"#{record_id}",
                exact=True,
            )
        )

    if action == "ban":

        click_button(
            admin,
            "用户管理",
        )

        row = find_row(buyer_id)

        expect(
            row.locator(".status")
        ).to_have_text(
            "正常",
            timeout=TIMEOUT,
        )

        row.get_by_role(
            "button",
            name="封禁",
            exact=True,
        ).click()

        expect(
            row.locator(".status")
        ).to_have_text(
            "已封禁",
            timeout=TIMEOUT,
        )

        expect(
            admin.locator(".notice.success")
        ).to_contain_text(
            f"用户 #{buyer_id} 已封禁",
            timeout=TIMEOUT,
        )

        reason = "ACCOUNT_BANNED"

    elif action == "off-shelf":

        click_button(
            admin,
            "商品管理",
        )

        row = find_row(product_id)

        expect(
            row.locator(".status")
        ).to_have_text(
            "交易中",
            timeout=TIMEOUT,
        )

        row.get_by_role(
            "button",
            name="强制下架",
            exact=True,
        ).click()

        expect(
            row.locator(".status")
        ).to_have_text(
            "已下架",
            timeout=TIMEOUT,
        )

        expect(
            row.get_by_role(
                "button",
                name="强制下架",
                exact=True,
            )
        ).to_have_count(0)

        expect(
            admin.locator(".notice.success")
        ).to_contain_text(
            f"商品 #{product_id} 已强制下架",
            timeout=TIMEOUT,
        )

        reason = "ADMIN_OFF_SHELF"

    else:

        raise ValueError(
            f"Unsupported governance action: {action}"
        )

    expect_trade_status(
        seller,
        "已取消",
    )

    expect_no_contact(seller)
    expect_no_operations(seller)

    if action == "off-shelf":

        expect_trade_status(
            buyer,
            "已取消",
        )

        expect_no_contact(buyer)
        expect_no_operations(buyer)

    cancelled = verify_cancelled(
        connection,
        product_id,
        trade_id,
        reason,
    )

    if action == "ban":

        rows = query_database(
            connection,
            """
            SELECT status
            FROM users
            WHERE id = %s
            """,
            (buyer_id,),
        )

        check(
            len(rows) == 1
            and rows[0]["status"] == "BANNED",
            "E09: Buyer account banned in database",
        )

        row = find_row(buyer_id)

        row.get_by_role(
            "button",
            name="解封",
            exact=True,
        ).click()

        expect(
            row.locator(".status")
        ).to_have_text(
            "正常",
            timeout=TIMEOUT,
        )

        expect(
            admin.locator(".notice.success")
        ).to_contain_text(
            f"用户 #{buyer_id} 已解封",
            timeout=TIMEOUT,
        )

        rows = query_database(
            connection,
            """
            SELECT status
            FROM users
            WHERE id = %s
            """,
            (buyer_id,),
        )

        check(
            len(rows) == 1
            and rows[0]["status"] == "ACTIVE",
            "E09: Buyer account restored",
        )

        check(
            get_trade(
                connection,
                trade_id,
            ) == cancelled,
            "E09: Unban does not restore trade",
        )

        check(
            get_product(
                connection,
                product_id,
            )["status"] == "OFF_SHELF",
            "E09: Unban does not republish product",
        )

    print(
        f"[PASS] E09: Full browser governance ({action})"
    )


def test_admin_ban(
    connection,
    clients,
    product_id,
    accounts,
    pages,
):

    test_admin_governance(
        connection,
        clients,
        product_id,
        accounts,
        pages,
        "ban",
    )


def test_admin_off_shelf(
    connection,
    clients,
    product_id,
    accounts,
    pages,
):

    test_admin_governance(
        connection,
        clients,
        product_id,
        accounts,
        pages,
        "off-shelf",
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
            "E01-E03/E10: Normal fulfillment",
            test_normal_fulfillment,
        ),
        (
            "E04: Extension",
            test_extension,
        ),
        (
            "E05-E06: Cancellation and republish",
            test_cancellation_and_republish,
        ),
        (
            "E07: Automatic timeout",
            test_timeout,
        ),
        (
            "E08: Administrator cancellation",
            test_admin_cancellation,
        ),
        (
            "E09: Administrator ban",
            test_admin_ban,
        ),
        (
            "E09: Administrator off-shelf",
            test_admin_off_shelf,
        ),
    ]

    with sync_playwright() as playwright:

        browser = __import__(
            "browser_config"
        ).launch_browser(
            playwright,
            headless=True,
        )

        try:

            for index, (
                name,
                test_function,
            ) in enumerate(
                scenarios,
                start=1,
            ):

                print(
                    f"\nProgress: "
                    f"{index}/{len(scenarios)}"
                )

                run_scenario(
                    name,
                    browser_scenario(
                        browser,
                        test_function,
                    ),
                    password,
                )

        finally:

            browser.close()

    print("\n" + "=" * 60)

    print(
        "ALL 10 DAY32 E2E TEST GROUPS PASSED"
    )

    print("=" * 60)


if __name__ == "__main__":
    main()